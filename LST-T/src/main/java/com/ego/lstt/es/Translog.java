package com.ego.lstt.es;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.logging.Logger;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;

/**
 * Translog类 - 事务日志(WAL)实现
 * 用于记录所有写入操作，确保在segment刷盘前数据不会丢失
 * 实现了接近ES的WAL机制：大小限制、定期同步、分段写入、循环覆盖、安全同步
 * 增强功能：健壮的校验和机制、循环文件覆盖、安全同步到磁盘
 */
public class Translog {
    private static final Logger logger = Logger.getLogger(Translog.class.getName());
    
    // 配置参数
    private static final long DEFAULT_MAX_SIZE_BYTES = 512 * 1024 * 1024; // 默认最大512MB
    private static final long DEFAULT_SYNC_INTERVAL_MS = 5000; // 默认5秒同步一次
    private static final int DEFAULT_RETENTION_COUNT = 5; // 保留最近5个translog文件
    private static final int DEFAULT_FILE_SIZE_LIMIT_BYTES = 64 * 1024 * 1024; // 单个文件大小限制64MB
    
    private final Path translogDir;
    private final String indexName;
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();
    private RandomAccessFile writer;
    private FileChannel channel;
    private Path currentTranslogPath;
    private long operationCount = 0;
    private long currentSizeBytes = 0;
    private long currentFileSizeBytes = 0;
    private long currentFileId = 0;
    private int highestCommittedSequenceNumber = -1;
    private int currentSequenceNumber = 0;
    
    // 配置参数
    private final long maxSizeBytes;
    private final long syncIntervalMs;
    private final int retentionCount;
    private final long fileSizeLimitBytes;
    
    // 事务状态追踪
    private final Map<Integer, Boolean> committedOperations = new ConcurrentHashMap<>();
    
    // 同步线程
    private ScheduledExecutorService syncExecutor;
    private final DateTimeFormatter formatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");
    private final Map<String, TranslogOperationType> operationTypeMap = new HashMap<>();
    
    /**
     * 事务日志操作类型枚举
     */
    public enum TranslogOperationType {
        ADD, UPDATE, DELETE
    }
    
    public Translog(String indexName, String dataDirectory) {
        this(indexName, dataDirectory, DEFAULT_MAX_SIZE_BYTES, DEFAULT_SYNC_INTERVAL_MS, DEFAULT_RETENTION_COUNT, DEFAULT_FILE_SIZE_LIMIT_BYTES);
    }
    
    public Translog(String indexName, String dataDirectory, long maxSizeBytes, long syncIntervalMs, int retentionCount) {
        this(indexName, dataDirectory, maxSizeBytes, syncIntervalMs, retentionCount, DEFAULT_FILE_SIZE_LIMIT_BYTES);
    }
    
    public Translog(String indexName, String dataDirectory, long maxSizeBytes, long syncIntervalMs, int retentionCount, long fileSizeLimitBytes) {
        this.indexName = indexName;
        this.maxSizeBytes = maxSizeBytes;
        this.syncIntervalMs = syncIntervalMs;
        this.retentionCount = retentionCount;
        this.fileSizeLimitBytes = fileSizeLimitBytes;
        
        // 初始化操作类型映射
        operationTypeMap.put("ADD", TranslogOperationType.ADD);
        operationTypeMap.put("UPDATE", TranslogOperationType.UPDATE);
        operationTypeMap.put("DELETE", TranslogOperationType.DELETE);
        
        try {
            // 创建translog专用目录
            this.translogDir = Paths.get(dataDirectory).resolve("translog");
            Files.createDirectories(translogDir);
            logger.info("Translog directory: " + translogDir);
            
            // 恢复最大的文件ID
            recoverFileState();
            
            // 创建或打开当前translog文件
            rollNewTranslogFile();
            
            // 启动定期同步任务
            startSyncTask();
        } catch (IOException e) {
            throw new RuntimeException("Failed to initialize translog", e);
        }
    }
    
    /**
     * 恢复最大的文件ID和事务状态
     */
    private void recoverFileState() throws IOException {
        List<Path> translogFiles = listTranslogFiles();
        if (translogFiles.isEmpty()) {
            currentFileId = 0;
            return;
        }
        
        // 找出最大的文件ID
        long maxId = -1;
        for (Path file : translogFiles) {
            String fileName = file.getFileName().toString();
            try {
                // 解析文件名中的ID
                String idStr = fileName.substring(fileName.indexOf('_') + 1, fileName.lastIndexOf('.'));
                long fileId = Long.parseLong(idStr);
                maxId = Math.max(maxId, fileId);
            } catch (Exception e) {
                logger.warning("Failed to parse file ID from " + fileName);
            }
        }
        
        currentFileId = maxId + 1; // 下一个文件ID
        logger.info("Recovered max file ID: " + (currentFileId - 1) + ", next file ID: " + currentFileId);
    }
    
    /**
     * 滚动创建新的translog文件（循环覆盖机制）
     */
    private void rollNewTranslogFile() throws IOException {
        lock.writeLock().lock();
        try {
            // 关闭当前文件并确保安全同步
            if (writer != null) {
                syncToDisk(true);
                writer.close();
                channel.close();
            }
            
            // 使用循环ID命名，支持循环覆盖
            currentTranslogPath = translogDir.resolve(indexName + "_" + currentFileId + ".translog");
            
            // 创建或覆盖文件
            writer = new RandomAccessFile(currentTranslogPath.toFile(), "rw");
            channel = writer.getChannel();
            
            // 写入文件头信息
            String fileHeader = "TRANLOG_V1:" + Instant.now().toString() + "\n";
            writer.write(fileHeader.getBytes(StandardCharsets.UTF_8));
            
            currentFileSizeBytes = fileHeader.getBytes(StandardCharsets.UTF_8).length;
            
            logger.info("Rolled new translog file: " + currentTranslogPath.getFileName() + ", ID: " + currentFileId);
            
            // 递增文件ID，准备下次循环
            currentFileId++;
            
            // 清理旧的translog文件（循环覆盖）
            cleanupOldTranslogFiles();
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    /**
     * 启动定期同步任务
     */
    private void startSyncTask() {
        syncExecutor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "translog-sync-thread");
            thread.setDaemon(true);
            return thread;
        });
        
        syncExecutor.scheduleAtFixedRate(this::sync, syncIntervalMs, syncIntervalMs, TimeUnit.MILLISECONDS);
        logger.info("Started translog sync task with interval: " + syncIntervalMs + "ms");
    }
    
    /**
     * 同步translog到磁盘（安全同步）
     */
    public void sync() {
        syncToDisk(false);
    }
    
    /**
     * 获取事务日志当前大小（字节）
     * @return 当前事务日志大小
     */
    public long getSizeInBytes() {
        lock.readLock().lock();
        try {
            return currentSizeBytes;
        } finally {
            lock.readLock().unlock();
        }
    }
    
    /**
     * 刷新事务日志，确保所有操作都持久化
     * 并在可能的情况下清理不再需要的日志数据
     */
    public void flush() {
        lock.writeLock().lock();
        try {
            // 强制同步到磁盘
            syncToDisk(true);
            
            // 检查是否需要滚动到新文件
            if (currentFileSizeBytes > fileSizeLimitBytes) {
                rollNewTranslogFile();
            }
            
            logger.info("Translog flushed successfully");
        } catch (IOException e) {
            logger.severe("Failed to flush translog: " + e.getMessage());
            throw new RuntimeException("Failed to flush translog", e);
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    /**
     * 安全同步到磁盘，确保数据真正持久化
     * @param forceFullSync 是否强制完全同步
     */
    private void syncToDisk(boolean forceFullSync) {
        lock.readLock().lock();
        try {
            if (channel != null) {
                // 使用FileChannel的force方法确保数据和元数据都写入磁盘
                channel.force(true); // true表示同时刷新数据和元数据
                
                // 更新已提交的序列号
                if (forceFullSync) {
                    highestCommittedSequenceNumber = currentSequenceNumber - 1;
                }
                
                logger.fine("Translog safely synced to disk, highest committed sequence: " + highestCommittedSequenceNumber);
            }
        } catch (IOException e) {
            logger.severe("Failed to safely sync translog: " + e.getMessage());
        } finally {
            lock.readLock().unlock();
        }
    }
    
    /**
     * 清理旧的translog文件，实现循环覆盖机制
     */
    private void cleanupOldTranslogFiles() throws IOException {
        List<Path> translogFiles = listTranslogFiles();
        if (translogFiles.size() <= retentionCount) {
            return;
        }
        
        // 构建文件ID到文件路径的映射
        Map<Long, Path> idToFileMap = new HashMap<>();
        List<Long> fileIds = new ArrayList<>();
        
        for (Path file : translogFiles) {
            if (!file.equals(currentTranslogPath)) { // 跳过当前文件
                String fileName = file.getFileName().toString();
                try {
                    // 解析文件名中的ID
                    String idStr = fileName.substring(fileName.indexOf('_') + 1, fileName.lastIndexOf('.'));
                    long fileId = Long.parseLong(idStr);
                    idToFileMap.put(fileId, file);
                    fileIds.add(fileId);
                } catch (Exception e) {
                    logger.warning("Failed to parse file ID from " + fileName);
                }
            }
        }
        
        // 按ID排序，删除最旧的文件
        Collections.sort(fileIds);
        int filesToDelete = fileIds.size() - retentionCount + 1; // 保留比retentionCount少一个，因为当前文件不在列表中
        
        for (int i = 0; i < Math.max(0, filesToDelete); i++) {
            long fileIdToDelete = fileIds.get(i);
            Path fileToDelete = idToFileMap.get(fileIdToDelete);
            if (fileToDelete != null) {
                Files.delete(fileToDelete);
                logger.info("Deleted old translog file in cycle: " + fileToDelete.getFileName());
            }
        }
        
        // 检查总大小，防止无限增长
        checkTotalSizeLimit();
    }
    
    /**
     * 检查translog总大小是否超过限制
     */
    private void checkTotalSizeLimit() throws IOException {
        List<Path> translogFiles = listTranslogFiles();
        long totalSize = 0;
        
        for (Path file : translogFiles) {
            totalSize += Files.size(file);
        }
        
        // 如果总大小超过限制，删除更多的旧文件
        while (totalSize > maxSizeBytes && translogFiles.size() > 1) { // 至少保留一个文件
            // 找到最旧的文件（ID最小的）
            Path oldestFile = null;
            long minId = Long.MAX_VALUE;
            
            for (Path file : translogFiles) {
                if (!file.equals(currentTranslogPath)) {
                    String fileName = file.getFileName().toString();
                    try {
                        String idStr = fileName.substring(fileName.indexOf('_') + 1, fileName.lastIndexOf('.'));
                        long fileId = Long.parseLong(idStr);
                        if (fileId < minId) {
                            minId = fileId;
                            oldestFile = file;
                        }
                    } catch (Exception e) {
                        // 忽略格式不正确的文件
                    }
                }
            }
            
            if (oldestFile != null) {
                long fileSize = Files.size(oldestFile);
                Files.delete(oldestFile);
                totalSize -= fileSize;
                translogFiles.remove(oldestFile);
                logger.info("Deleted translog file due to size limit: " + oldestFile.getFileName());
            } else {
                break; // 没有更多可删除的文件了
            }
        }
    }
    
    /**
     * 列出所有translog文件
     */
    private List<Path> listTranslogFiles() throws IOException {
        List<Path> files = new ArrayList<>();
        
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(translogDir, indexName + "_*.translog")) {
            for (Path entry : stream) {
                files.add(entry);
            }
        }
        
        return files;
    }
    
    /**
     * 记录文档添加操作到translog
     * @param document 要添加的文档
     * @param docId 文档ID
     */
    public void logDocumentAddition(Document document, String docId) {
        logOperation(TranslogOperationType.ADD, docId, document);
    }
    
    /**
     * 记录添加文档操作
     * @param docId 文档ID
     * @param document 要添加的文档
     */
    public void addDocument(String docId, Document document) {
        logDocumentAddition(document, docId);
    }
    
    /**
     * 记录文档更新操作到translog
     * @param document 更新后的文档
     * @param docId 文档ID
     */
    public void logDocumentUpdate(Document document, String docId) {
        logOperation(TranslogOperationType.UPDATE, docId, document);
    }
    
    /**
     * 记录文档更新操作到translog（支持旧文档ID）
     * @param oldDocId 旧文档ID
     * @param newDocId 新文档ID
     * @param document 更新后的文档
     */
    public void logDocumentUpdate(String oldDocId, String newDocId, Document document) {
        // 先记录删除旧文档，再记录添加新文档
        logOperation(TranslogOperationType.DELETE, oldDocId, null);
        logOperation(TranslogOperationType.ADD, newDocId, document);
    }
    
    /**
     * 记录更新文档操作
     * @param oldDocId 旧文档ID
     * @param newDocId 新文档ID
     * @param newDocument 新文档内容
     */
    public void updateDocument(String oldDocId, String newDocId, Document newDocument) {
        logDocumentUpdate(oldDocId, newDocId, newDocument);
    }
    
    /**
     * 记录文档删除操作到translog
     * @param docId 要删除的文档ID
     */
    public void logDocumentDeletion(String docId) {
        logOperation(TranslogOperationType.DELETE, docId, null);
    }
    
    /**
     * 记录删除文档操作
     * @param docId 要删除的文档ID
     */
    public void deleteDocument(String docId) {
        logDocumentDeletion(docId);
    }
    
    /**
     * 通用的操作记录方法（增强版，支持序列号和安全同步）
     */
    private void logOperation(TranslogOperationType type, String docId, Document document) {
        lock.writeLock().lock();
        try {
            int sequenceNumber = currentSequenceNumber++;
            
            // 创建操作记录，添加序列号和元数据
            String content = (document != null) ? serializeDocument(document) : "";
            String timestamp = Instant.now().toString();
            String operationData = sequenceNumber + ":" + type + ":" + docId + ":" + timestamp + ":" + content;
            
            // 计算健壮的校验和
            String checksum = calculateChecksum(operationData);
            String operation = operationData + ":" + checksum + "\n";
            
            // 写入操作
            byte[] operationBytes = operation.getBytes(StandardCharsets.UTF_8);
            writer.write(operationBytes);
            
            // 更新大小统计
            currentFileSizeBytes += operationBytes.length;
            currentSizeBytes += operationBytes.length;
            operationCount++;
            
            // 标记操作已记录但未提交
            committedOperations.put(sequenceNumber, false);
            
            // 检查单个文件大小限制
            if (currentFileSizeBytes >= fileSizeLimitBytes) {
                logger.info("Translog file reached size limit: " + currentFileSizeBytes + " bytes, rolling new file");
                rollNewTranslogFile();
            }
            
            logger.fine("Logged operation #" + sequenceNumber + ": " + type + " for docId: " + docId);
        } catch (IOException e) {
            logger.severe("Failed to log operation " + type + ": " + e.getMessage());
            throw new RuntimeException("Failed to write to translog", e);
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    /**
     * 计算健壮的校验和（使用SHA-1）
     */
    private String calculateChecksum(String data) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-1");
            byte[] checksumBytes = md.digest(data.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : checksumBytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            // 如果SHA-1不可用，使用备用校验和算法
            logger.warning("SHA-1 not available, using fallback checksum");
            int checksum = 0;
            for (char c : data.toCharArray()) {
                checksum = (checksum << 1) ^ c;
            }
            return Integer.toHexString(checksum);
        }
    }
    
    /**
     * 序列化文档为字符串
     * @param document 文档对象
     * @return 序列化后的字符串
     */
    private String serializeDocument(Document document) {
        StringBuilder sb = new StringBuilder();
        for (String fieldName : document.getFieldNames()) {
            sb.append(fieldName).append("=")
              .append(document.getField(fieldName)).append(",");
        }
        if (sb.length() > 0) {
            sb.setLength(sb.length() - 1); // 移除最后一个逗号
        }
        return sb.toString();
    }
    
    /**
     * 从translog恢复数据
     * @return 可恢复的操作列表
     */
    public List<TranslogOperation> recover() {
        List<TranslogOperation> operations = new ArrayList<>();
        
        lock.readLock().lock();
        try {
            List<Path> translogFiles = listTranslogFiles();
            
            // 按修改时间排序，确保按顺序恢复
            translogFiles.sort(Comparator.comparingLong(p -> p.toFile().lastModified()));
            
            for (Path file : translogFiles) {
                try (BufferedReader reader = Files.newBufferedReader(file)) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        try {
                            TranslogOperation operation = parseOperation(line);
                            if (operation != null) {
                                operations.add(operation);
                            }
                        } catch (Exception e) {
                            logger.warning("Failed to parse translog line from " + 
                                          file.getFileName() + ": " + line + ", error: " + e.getMessage());
                        }
                    }
                } catch (IOException e) {
                    logger.severe("Failed to read translog file " + 
                                 file.getFileName() + ": " + e.getMessage());
                }
            }
            
            logger.info("Recovered " + operations.size() + " operations from " + 
                       translogFiles.size() + " translog files");
        } catch (IOException e) {
            logger.severe("Failed to list translog files: " + e.getMessage());
            throw new RuntimeException("Failed to recover from translog", e);
        } finally {
            lock.readLock().unlock();
        }
        
        return operations;
    }
    
    /**
     * 解析translog操作行（支持序列号和增强校验和）
     * @param line translog中的一行
     * @return 解析后的操作对象
     */
    private TranslogOperation parseOperation(String line) {
        // 跳过文件头
        if (line.startsWith("TRANLOG_V1:")) {
            return null;
        }
        
        // 分割行，最后一部分是校验和
        int lastColonIndex = line.lastIndexOf(':');
        if (lastColonIndex == -1) {
            logger.warning("Invalid translog line format: " + line);
            return null;
        }
        
        String operationData = line.substring(0, lastColonIndex);
        String checksumStr = line.substring(lastColonIndex + 1);
        
        try {
            // 验证校验和
            String actualChecksum = calculateChecksum(operationData);
            
            if (!checksumStr.equals(actualChecksum)) {
                logger.warning("Checksum mismatch for translog line: " + line + 
                              " Expected: " + checksumStr + " Actual: " + actualChecksum);
                return null;
            }
            
            // 解析操作数据，格式: sequenceNumber:type:docId:timestamp:content
            String[] parts = operationData.split(":", 5);
            if (parts.length < 3) {
                logger.warning("Insufficient parts in translog line: " + line);
                return null;
            }
            
            int sequenceNumber = Integer.parseInt(parts[0]);
            String typeStr = parts[1];
            String docId = parts[2];
            TranslogOperationType type = operationTypeMap.get(typeStr);
            
            if (type == null) {
                logger.warning("Unknown operation type: " + typeStr);
                return null;
            }
            
            Document document = null;
            if (parts.length > 4 && !parts[4].isEmpty()) {
                document = deserializeDocument(parts[4]);
            }
            
            // 更新最高序列号
            if (sequenceNumber > highestCommittedSequenceNumber) {
                highestCommittedSequenceNumber = sequenceNumber;
            }
            
            return new TranslogOperation(type, docId, document);
        } catch (NumberFormatException e) {
            logger.warning("Invalid sequence number or checksum format in line: " + line);
            return null;
        }
    }
    
    /**
     * 反序列化文档
     * @param content 序列化的文档内容
     * @return 文档对象
     */
    private Document deserializeDocument(String content) {
        Document document = new Document();
        if (content == null || content.isEmpty()) {
            return document;
        }
        
        String[] fields = content.split(",");
        for (String field : fields) {
            String[] keyValue = field.split("=", 2);
            if (keyValue.length == 2) {
                document.addField(keyValue[0], keyValue[1]);
            }
        }
        
        return document;
    }
    
    /**
     * 清空translog（通常在成功刷新所有segment后调用）
     */
    public void clear() {
        lock.writeLock().lock();
        try {
            // 关闭并删除所有translog文件
            if (writer != null) {
                syncToDisk(true);
                writer.close();
                channel.close();
                writer = null;
                channel = null;
            }
            
            List<Path> translogFiles = listTranslogFiles();
            for (Path file : translogFiles) {
                Files.delete(file);
                logger.info("Deleted translog file during clear: " + file.getFileName());
            }
            
            // 重置状态
            operationCount = 0;
            currentSizeBytes = 0;
            currentFileSizeBytes = 0;
            highestCommittedSequenceNumber = -1;
            currentSequenceNumber = 0;
            committedOperations.clear();
            
            // 创建新的translog文件
            rollNewTranslogFile();
            
            logger.info("Translog cleared safely, all operations flushed to segments");
        } catch (IOException e) {
            logger.severe("Failed to clear translog: " + e.getMessage());
            throw new RuntimeException("Failed to clear translog", e);
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    /**
     * 获取当前translog大小
     */
    public long getCurrentSizeBytes() {
        lock.readLock().lock();
        try {
            return currentSizeBytes;
        } finally {
            lock.readLock().unlock();
        }
    }
    
    /**
     * 获取translog中的操作数量
     * @return 操作数量
     */
    public long getOperationCount() {
        lock.readLock().lock();
        try {
            return operationCount;
        } finally {
            lock.readLock().unlock();
        }
    }
    
    /**
     * 关闭translog（安全关闭）
     */
    public void close() {
        lock.writeLock().lock();
        try {
            // 停止同步任务
            if (syncExecutor != null) {
                syncExecutor.shutdown();
                try {
                    if (!syncExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                        syncExecutor.shutdownNow();
                    }
                } catch (InterruptedException e) {
                    syncExecutor.shutdownNow();
                    Thread.currentThread().interrupt();
                }
                logger.info("Translog sync task stopped");
            }
            
            // 安全关闭写入器，确保所有数据都写入磁盘
            if (writer != null) {
                syncToDisk(true);
                writer.close();
                writer = null;
                if (channel != null) {
                    channel.close();
                    channel = null;
                }
                logger.info("Translog writer closed safely");
            }
            
            // 清空事务状态
            committedOperations.clear();
        } catch (IOException e) {
            logger.severe("Failed to close translog: " + e.getMessage());
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    /**
     * 获取最高提交的序列号
     * @return 序列号
     */
    public int getHighestCommittedSequenceNumber() {
        lock.readLock().lock();
        try {
            return highestCommittedSequenceNumber;
        } finally {
            lock.readLock().unlock();
        }
    }
    
    /**
     * 强制同步特定序列号之前的所有操作
     * @param sequenceNumber 要同步到的序列号
     */
    public void forceSyncUpToSequence(int sequenceNumber) {
        if (sequenceNumber > highestCommittedSequenceNumber) {
            syncToDisk(true);
            logger.info("Forced sync up to sequence: " + sequenceNumber);
        }
    }
    
    /**
     * TranslogOperation类 - 表示translog中的一个操作
     */
    public static class TranslogOperation {
        private final TranslogOperationType type;
        private final String docId;
        private final Document document;
        
        public TranslogOperation(TranslogOperationType type, String docId, Document document) {
            this.type = type;
            this.docId = docId;
            this.document = document;
        }
        
        public TranslogOperationType getType() {
            return type;
        }
        
        public String getDocId() {
            return docId;
        }
        
        public Document getDocument() {
            return document;
        }
    }
    
    /**
     * 安全关闭translog
     */
    /**
     * 安全关闭translog
     */
    @Override
    protected void finalize() throws Throwable {
        try {
            close();
        } finally {
            super.finalize();
        }
    }
}