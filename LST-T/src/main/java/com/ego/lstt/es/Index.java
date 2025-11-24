package com.ego.lstt.es;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;
import java.time.Instant;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Index类 - 索引管理
 * 管理多个Segment，提供索引写入和查询的高级接口，支持持久化操作
 * 实现了自动刷新机制、定期flush策略和基于时间与大小的触发条件
 * 这是Lucene中Index概念的简化实现，集成了Elasticsearch的持久化机制
 */
public class Index {
    private static final Logger logger = Logger.getLogger(Index.class.getName());
    
    // 默认配置参数
    private static final int DEFAULT_MAX_DOCS_PER_SEGMENT = 1000;
    private static final long DEFAULT_REFRESH_INTERVAL_MS = 10000; // 默认10秒刷新一次
    private static final long DEFAULT_FLUSH_INTERVAL_MS = 30000; // 默认30秒flush一次
    private static final long DEFAULT_FLUSH_SIZE_BYTES = 10 * 1024 * 1024; // 默认10MB
    private static final long DEFAULT_TRANSLOG_FLUSH_THRESHOLD_SIZE = 512 * 1024 * 1024; // 默认512MB
    private static final int DEFAULT_MERGE_THRESHOLD = 5; // 默认合并阈值
    private static final long DEFAULT_MERGE_SCHEDULE_INTERVAL_MS = 30000; // 默认30秒合并检查一次
    
    // 索引名称
    private final String name;
    
    // 存储所有的Segment
    private final List<Segment> segments;
    
    // 当前活跃的Segment（用于写入）
    private Segment activeSegment;
    
    // 用于生成Segment名称的计数器
    private final AtomicInteger segmentCounter;
    
    // 最大文档数阈值，超过后创建新的Segment
    private final int maxDocsPerSegment;
    
    // 数据目录
    private final String dataDirectory;
    
    // 事务日志
    private Translog translog;
    
    // Segment写入器
    private SegmentWriter segmentWriter;
    
    // 定时任务执行器
    private ScheduledExecutorService scheduler;
    
    // 最后一次刷新时间
    private Instant lastRefreshTime;
    
    // 最后一次flush时间
    private Instant lastFlushTime;
    
    // 最后一次合并时间
    private Instant lastMergeTime;
    
    // 用于同步操作的锁
    private final ReentrantLock refreshLock = new ReentrantLock();
    private final ReentrantLock flushLock = new ReentrantLock();
    private final ReentrantLock mergeLock = new ReentrantLock();
    
    // 配置参数
    private final long refreshIntervalMs;
    private final long flushIntervalMs;
    private final long flushSizeBytes;
    private final long translogFlushThresholdSize;
    private final int mergeThreshold;
    private final long mergeScheduleIntervalMs;
    
    // 索引大小估计
    private final AtomicInteger estimatedSizeBytes = new AtomicInteger(0);
    
    /**
     * 创建新的索引（不加载现有数据）
     * @param name 索引名称
     */
    public Index(String name) {
        this(name, DEFAULT_MAX_DOCS_PER_SEGMENT, null, false);
    }
    
    /**
     * 创建新的索引（不加载现有数据）
     * @param name 索引名称
     * @param maxDocsPerSegment 每个Segment的最大文档数
     */
    public Index(String name, int maxDocsPerSegment) {
        this(name, maxDocsPerSegment, null, false);
    }
    
    /**
     * 创建新的索引（不加载现有数据）
     * @param name 索引名称
     * @param maxDocsPerSegment 每个Segment的最大文档数
     * @param dataDirectory 数据目录
     */
    public Index(String name, int maxDocsPerSegment, String dataDirectory) {
        this(name, maxDocsPerSegment, dataDirectory, false);
    }
    
    /**
     * 创建或加载索引
     * @param name 索引名称
     * @param maxDocsPerSegment 每个Segment的最大文档数
     * @param dataDirectory 数据目录
     * @param loadFromDisk 是否从磁盘加载现有索引
     */
    public Index(String name, int maxDocsPerSegment, String dataDirectory, boolean loadFromDisk) {
        this(name, maxDocsPerSegment, dataDirectory, loadFromDisk,
             DEFAULT_REFRESH_INTERVAL_MS, DEFAULT_FLUSH_INTERVAL_MS,
             DEFAULT_FLUSH_SIZE_BYTES, DEFAULT_TRANSLOG_FLUSH_THRESHOLD_SIZE);
    }
    
    /**
     * 创建或加载索引（完整参数版本）
     * @param name 索引名称
     * @param maxDocsPerSegment 每个Segment的最大文档数
     * @param dataDirectory 数据目录
     * @param loadFromDisk 是否从磁盘加载现有索引
     * @param refreshIntervalMs 自动刷新间隔（毫秒）
     * @param flushIntervalMs 自动flush间隔（毫秒）
     * @param flushSizeBytes 基于大小的flush阈值（字节）
     * @param translogFlushThresholdSize 事务日志flush阈值（字节）
     */
    public Index(String name, int maxDocsPerSegment, String dataDirectory, boolean loadFromDisk,
                long refreshIntervalMs, long flushIntervalMs, long flushSizeBytes, long translogFlushThresholdSize) {
        this(name, maxDocsPerSegment, dataDirectory, loadFromDisk,
             refreshIntervalMs, flushIntervalMs, flushSizeBytes, translogFlushThresholdSize,
             DEFAULT_MERGE_THRESHOLD, DEFAULT_MERGE_SCHEDULE_INTERVAL_MS);
    }
    
    /**
     * 创建或加载索引（包含合并配置参数）
     * @param name 索引名称
     * @param maxDocsPerSegment 每个Segment的最大文档数
     * @param dataDirectory 数据目录
     * @param loadFromDisk 是否从磁盘加载现有索引
     * @param refreshIntervalMs 自动刷新间隔（毫秒）
     * @param flushIntervalMs 自动flush间隔（毫秒）
     * @param flushSizeBytes 基于大小的flush阈值（字节）
     * @param translogFlushThresholdSize 事务日志flush阈值（字节）
     * @param mergeThreshold 段合并阈值
     * @param mergeScheduleIntervalMs 段合并检查间隔（毫秒）
     */
    public Index(String name, int maxDocsPerSegment, String dataDirectory, boolean loadFromDisk,
                long refreshIntervalMs, long flushIntervalMs, long flushSizeBytes, long translogFlushThresholdSize,
                int mergeThreshold, long mergeScheduleIntervalMs) {
        this.name = name;
        this.segments = new ArrayList<>();
        this.segmentCounter = new AtomicInteger(0);
        this.maxDocsPerSegment = maxDocsPerSegment;
        this.dataDirectory = dataDirectory != null ? dataDirectory : "./data/" + name;
        this.refreshIntervalMs = refreshIntervalMs;
        this.flushIntervalMs = flushIntervalMs;
        this.flushSizeBytes = flushSizeBytes;
        this.translogFlushThresholdSize = translogFlushThresholdSize;
        this.mergeThreshold = mergeThreshold;
        this.mergeScheduleIntervalMs = mergeScheduleIntervalMs;
        
        // 初始化时间戳
        this.lastRefreshTime = Instant.now();
        this.lastFlushTime = Instant.now();
        this.lastMergeTime = Instant.now();
        
        // 初始化持久化组件
        try {
            // 创建数据目录
            Path dirPath = Paths.get(this.dataDirectory);
            Files.createDirectories(dirPath);
            
            // 初始化事务日志
            this.translog = new Translog(name, this.dataDirectory);
            
            // 初始化Segment写入器
            this.segmentWriter = new SegmentWriter(this.dataDirectory);
            
            logger.info("Index initialized with data directory: " + this.dataDirectory);
            logger.info("Refresh interval: " + refreshIntervalMs + "ms, Flush interval: " + flushIntervalMs + "ms");
            logger.info("Flush size threshold: " + flushSizeBytes + " bytes");
        } catch (IOException e) {
            logger.severe("Failed to initialize index persistence components: " + e.getMessage());
            throw new RuntimeException("Failed to initialize index", e);
        }
        
        if (loadFromDisk) {
            // 从磁盘加载现有索引
            loadFromDisk();
        } else {
            // 创建第一个活跃的Segment
            this.activeSegment = createNewSegment();
        }
        
        // 启动定时任务
        startScheduledTasks();
    }
    
    /**
     * 启动定时任务
     */
    private void startScheduledTasks() {
        scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "index-scheduler-thread");
            thread.setDaemon(true);
            return thread;
        });
        
        // 定期刷新任务
        scheduler.scheduleAtFixedRate(this::scheduledRefresh, 
                                     refreshIntervalMs, refreshIntervalMs, TimeUnit.MILLISECONDS);
        
        // 定期flush任务
        scheduler.scheduleAtFixedRate(this::scheduledFlush, 
                                     flushIntervalMs, flushIntervalMs, TimeUnit.MILLISECONDS);
        
        // 定期合并任务
        scheduler.scheduleAtFixedRate(this::scheduledMerge, 
                                     mergeScheduleIntervalMs, mergeScheduleIntervalMs, TimeUnit.MILLISECONDS);
        
        logger.info("Started scheduled tasks for index: " + name);
        logger.info("Merge threshold: " + mergeThreshold + ", Merge schedule interval: " + mergeScheduleIntervalMs + "ms");
    }
    
    /**
     * 创建新的Segment
     * @return 新创建的Segment
     */
    private Segment createNewSegment() {
        String segmentName = name + "_segment_" + segmentCounter.incrementAndGet();
        Segment segment = new Segment(segmentName);
        
        // 设置事务日志
        segment.setTranslog(translog);
        
        segments.add(segment);
        logger.info("Created new segment: " + segmentName);
        return segment;
    }
    
    /**
     * 生成段名称
     */
    private String generateSegmentName() {
        return name + "_" + segmentCounter.incrementAndGet() + "_" + System.currentTimeMillis();
    }
    
    /**
     * 手动触发段合并
     */
    public void forceMerge() {
        if (mergeLock.tryLock()) {
            try {
                logger.info("Manual merge triggered for index: " + name);
                performMerge();
            } finally {
                mergeLock.unlock();
            }
        } else {
            logger.warning("Merge operation already in progress");
        }
    }
    
    /**
     * 强制合并所有段为一个段
     */
    public void forceMergeAll() {
        if (mergeLock.tryLock()) {
            try {
                logger.info("Force merge all triggered for index: " + name);
                
                while (segments.size() > 1) {
                    performMerge();
                    // 短暂暂停，避免CPU过度使用
                    Thread.sleep(10);
                }
                
                logger.info("Force merge all completed for index: " + name + ", final segment count: " + segments.size());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                logger.warning("Force merge all interrupted");
            } finally {
                mergeLock.unlock();
            }
        } else {
            logger.warning("Merge operation already in progress");
        }
    }
    
    /**
     * 添加文档到索引
     * @param document 要添加的文档
     * @return 文档ID（格式为：segmentId:docId）
     */
    public String addDocument(Document document) {
        try {
            // 生成文档ID
            String docId = activeSegment.getName() + ":" + activeSegment.getDocCount();
            
            // 记录操作到事务日志
            translog.addDocument(docId, document);
            
            // 添加文档到活跃Segment
            activeSegment.addDocument(docId, document);
            
            // 更新估计大小
            estimatedSizeBytes.addAndGet(estimateDocumentSize(document));
            
            // 检查是否需要创建新的Segment
            if (activeSegment.getDocCount() >= maxDocsPerSegment) {
                // 先将当前活跃segment刷盘
                flushActiveSegment();
                // 创建新的活跃segment
                activeSegment = createNewSegment();
            }
            
            // 检查是否需要触发flush（基于大小）
            if (estimatedSizeBytes.get() >= flushSizeBytes || translog.getSizeInBytes() >= translogFlushThresholdSize) {
                flushAll();
            }
            
            return docId;
        } catch (Exception e) {
            logger.severe("Failed to add document: " + e.getMessage());
            throw new RuntimeException("Failed to add document", e);
        }
    }
    
    /**
     * 估计文档大小（字节）
     */
    private int estimateDocumentSize(Document doc) {
        int size = 0;
        for (String fieldName : doc.getFieldNames()) {
            String fieldValue = doc.getField(fieldName);
            size += fieldName.length() + (fieldValue != null ? fieldValue.length() : 0);
        }
        return size;
    }
    
    /**
     * 在指定字段中搜索词项
     * @param fieldName 字段名
     * @param term 搜索词项
     * @return 匹配的文档列表
     */
    public List<Document> search(String fieldName, String term) {
        Set<Document> resultSet = new HashSet<>();
        
        // 在所有Segment中搜索
        for (Segment segment : segments) {
            Set<String> docIds = segment.search(fieldName, term);
            for (String docId : docIds) {
                // 跳过已删除的文档
                if (segment.isDeleted(docId)) {
                    continue;
                }
                Document doc = segment.getDocument(docId);
                if (doc != null) {
                    resultSet.add(doc);
                }
            }
        }
        
        return new ArrayList<>(resultSet);
    }
    
    /**
     * 复合查询：搜索包含多个词项的文档
     * @param fieldName 字段名
     * @param terms 搜索词项列表
     * @return 匹配的文档列表
     */
    public List<Document> searchPhrase(String fieldName, String... terms) {
        if (terms == null || terms.length == 0) {
            return Collections.emptyList();
        }
        
        // 先搜索第一个词项获取候选文档
        List<Document> results = search(fieldName, terms[0]);
        
        // 对剩余词项进行过滤
        for (int i = 1; i < terms.length; i++) {
            List<Document> nextResults = search(fieldName, terms[i]);
            results.retainAll(nextResults);
            
            // 如果没有结果，提前返回
            if (results.isEmpty()) {
                break;
            }
        }
        
        return results;
    }
    
    /**
     * 根据文档ID获取文档
     * @param docId 文档ID（格式为：segmentId:docId）
     * @return 文档对象，如果不存在返回null
     */
    public Document getDocument(String docId) {
        // 解析文档ID
        String[] parts = docId.split(":");
        if (parts.length != 2) {
            return null;
        }
        
        String segmentName = parts[0];
        String internalDocId = parts[1];
        
        // 在对应的Segment中查找文档
        for (Segment segment : segments) {
            if (segment.getName().equals(segmentName)) {
                // 检查文档是否被删除
                if (segment.isDeleted(internalDocId)) {
                    return null;
                }
                return segment.getDocument(internalDocId);
            }
        }
        
        return null;
    }
    
    /**
     * 删除文档
     * @param docId 文档ID（格式为：segmentId:docId）
     * @return 是否删除成功
     */
    public boolean deleteDocument(String docId) {
        try {
            // 解析文档ID
            String[] parts = docId.split(":");
            if (parts.length != 2) {
                return false;
            }
            
            String segmentName = parts[0];
            String internalDocId = parts[1];
            
            // 记录删除操作到事务日志
            translog.deleteDocument(docId);
            
            // 在对应的Segment中标记文档为删除
            for (Segment segment : segments) {
                if (segment.getName().equals(segmentName)) {
                    boolean deleted = segment.deleteDocument(internalDocId);
                    if (deleted) {
                        logger.info("Document deleted: " + docId);
                    }
                    return deleted;
                }
            }
            
            return false;
        } catch (Exception e) {
            logger.severe("Failed to delete document: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * 更新文档（实现为删除+添加模式）
     * @param docId 原文档ID（格式为：segmentId:docId）
     * @param newDocument 新文档内容
     * @return 更新后的文档ID（格式为：segmentId:docId）
     */
    public String updateDocument(String docId, Document newDocument) {
        try {
            // 1. 删除原文档
            boolean deleted = deleteDocument(docId);
            if (!deleted) {
                logger.warning("Original document not found for update: " + docId);
            }
            
            // 2. 添加新文档
            String newDocId = addDocument(newDocument);
            
            // 3. 记录更新操作到事务日志（先删除后添加的组合）
            translog.updateDocument(docId, newDocId, newDocument);
            
            logger.info("Document updated: " + docId + " -> " + newDocId);
            return newDocId;
        } catch (Exception e) {
            logger.severe("Failed to update document: " + e.getMessage());
            throw new RuntimeException("Failed to update document", e);
        }
    }
    
    /**
     * 获取索引中的文档总数
     * @return 文档总数
     */
    public int getDocCount() {
        int count = 0;
        for (Segment segment : segments) {
            count += segment.getDocCount();
        }
        return count;
    }
    
    /**
     * 获取索引中的Segment数量
     * @return Segment数量
     */
    public int getSegmentCount() {
        return segments.size();
    }
    
    /**
     * 获取索引名称
     * @return 索引名称
     */
    public String getName() {
        return name;
    }
    
    /**
     * 从磁盘加载索引
     */
    private void loadFromDisk() {
        try {
            // 先从translog恢复未刷盘的数据
            recoverFromTranslog();
            
            // 读取所有segment文件
            List<Path> segmentFiles = segmentWriter.listSegments();
            logger.info("Found " + segmentFiles.size() + " segment files");
            
            for (Path segmentPath : segmentFiles) {
                try {
                    // 读取segment
                    Segment segment = segmentWriter.readSegment(segmentPath);
                    segment.setTranslog(translog);
                    segments.add(segment);
                    logger.info("Loaded segment from disk: " + segment.getName());
                } catch (Exception e) {
                    logger.warning("Failed to load segment " + segmentPath + ": " + e.getMessage());
                }
            }
            
            // 创建新的活跃segment
            this.activeSegment = createNewSegment();
            
        } catch (Exception e) {
            logger.severe("Failed to load index from disk: " + e.getMessage());
            throw new RuntimeException("Failed to load index", e);
        }
    }
    
    /**
     * 从事务日志恢复数据
     */
    private void recoverFromTranslog() {
        try {
            List<Translog.TranslogOperation> operations = translog.recover();
            logger.info("Recovering " + operations.size() + " operations from translog");
            
            // 创建临时segment用于恢复
            Segment recoverySegment = createNewSegment();
            
            // 用于跟踪更新操作的文档ID映射
            Map<String, String> updateDocIdMap = new HashMap<>();
            
            for (Translog.TranslogOperation operation : operations) {
                if (Translog.TranslogOperationType.ADD == operation.getType()) {
                    // 恢复添加操作
                    String docId = operation.getDocId();
                    Document doc = operation.getDocument();
                    if (doc != null) {
                        recoverySegment.addDocument(docId, doc);
                    }
                } else if (Translog.TranslogOperationType.DELETE == operation.getType()) {
                    // 恢复删除操作
                    String docId = operation.getDocId();
                    // 解析文档ID以获取内部ID
                    String[] parts = docId.split(":");
                    if (parts.length == 2) {
                        String internalDocId = parts[1];
                        recoverySegment.deleteDocument(internalDocId);
                    }
                }
                // UPDATE操作在Translog中已经被拆分为DELETE+ADD，这里不需要额外处理
            }
            
            // 如果有恢复的数据，将其刷盘
            if (recoverySegment.getDocCount() > 0) {
                recoverySegment.flush(segmentWriter);
            }
            
            logger.info("Translog recovery completed successfully");
            
        } catch (Exception e) {
            logger.severe("Failed to recover from translog: " + e.getMessage());
            // 注意：在实际系统中，这里可能需要更复杂的错误处理
        }
    }
    
    /**
     * 定期刷新任务
     */
    private void scheduledRefresh() {
        try {
            if (refreshLock.tryLock()) {
                try {
                    long timeSinceLastRefresh = Instant.now().toEpochMilli() - lastRefreshTime.toEpochMilli();
                    if (timeSinceLastRefresh >= refreshIntervalMs) {
                        refresh();
                        lastRefreshTime = Instant.now();
                        logger.fine("Scheduled refresh completed for index: " + name);
                    }
                } finally {
                    refreshLock.unlock();
                }
            }
        } catch (Exception e) {
            logger.severe("Error during scheduled refresh: " + e.getMessage());
        }
    }
    
    /**
     * 定期段合并任务
     */
    private void scheduledMerge() {
        try {
            if (mergeLock.tryLock()) {
                try {
                    long timeSinceLastMerge = Instant.now().toEpochMilli() - lastMergeTime.toEpochMilli();
                    logger.fine("Checking for segment merge: current segment count " + segments.size() + 
                               ", time since last merge: " + timeSinceLastMerge + "ms");
                    
                    // 当段数量超过阈值时触发合并
                    if (segments.size() >= mergeThreshold) {
                        performMerge();
                        lastMergeTime = Instant.now();
                        logger.info("Scheduled merge completed for index: " + name + 
                                   ", segment count reduced from " + (segments.size() + 1) + " to " + segments.size());
                    }
                } finally {
                    mergeLock.unlock();
                }
            }
        } catch (Exception e) {
            logger.severe("Error during scheduled merge: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    /**
     * 执行段合并操作
     * 实现类似于Lucene的段合并策略，合并多个小的段为一个大的段
     */
    private void performMerge() {
        if (segments.size() < 2) {
            logger.fine("Not enough segments to merge (need at least 2)");
            return;
        }
        
        // 选择要合并的段
        List<Segment> segmentsToMerge = selectSegmentsForMerge();
        if (segmentsToMerge.isEmpty() || segmentsToMerge.size() < 2) {
            logger.fine("No suitable segments to merge");
            return;
        }
        
        try {
            logger.info("Starting merge operation with " + segmentsToMerge.size() + " segments");
            
            // 创建新的合并后的段
            String mergeSegmentName = generateSegmentName();
            Segment mergedSegment = new Segment(mergeSegmentName);
            
            // 将选中段的所有文档合并到新段中
            for (Segment segment : segmentsToMerge) {
                mergeSegmentInto(segment, mergedSegment);
            }
            
            // 将新段添加到段列表
            segments.add(mergedSegment);
            
            // 从段列表中移除被合并的段
            segments.removeAll(segmentsToMerge);
            
            logger.info("Merge completed successfully: merged " + segmentsToMerge.size() + 
                       " segments into " + mergedSegment.getName() + ", new segment count: " + segments.size());
            
        } catch (Exception e) {
            logger.severe("Error during segment merge: " + e.getMessage());
            e.printStackTrace();
        }
    }
    
    /**
     * 选择要合并的段
     * 实现简单的策略：选择最小的3-5个段进行合并
     */
    private List<Segment> selectSegmentsForMerge() {
        List<Segment> sortedSegments = new ArrayList<>(segments);
        
        // 按照文档数量排序（升序，优先合并小的段）
        sortedSegments.sort(Comparator.comparing(Segment::getDocCount));
        
        // 选择最小的3-5个段，或者段列表的一半（取较小值）
        int mergeCount = Math.min(Math.min(5, (sortedSegments.size() + 1) / 2), 3 + sortedSegments.size() / 10);
        
        // 确保至少选择2个段进行合并
        mergeCount = Math.max(2, Math.min(mergeCount, sortedSegments.size()));
        
        return new ArrayList<>(sortedSegments.subList(0, mergeCount));
    }
    
    /**
     * 将一个段合并到另一个段中
     */
    private void mergeSegmentInto(Segment sourceSegment, Segment targetSegment) {
        for (String docId : sourceSegment.getAllDocIdsIncludingDeleted()) {
            Document doc = sourceSegment.getDocument(docId);
            if (doc != null) {
                // 添加文档到目标段
                targetSegment.addDocument(docId, doc);
                
                // 如果文档在源段中被标记为删除，在目标段中也标记为删除
                if (sourceSegment.isDeleted(docId)) {
                    targetSegment.deleteDocument(docId);
                }
            }
        }
    }
    
    /**
     * 执行定时flush操作
     */
    private void scheduledFlush() {
        try {
            if (flushLock.tryLock()) {
                try {
                    logger.info("Performing scheduled flush for index: " + name);
                    
                    // 执行flush操作
                    flushAll();
                    
                    lastFlushTime = Instant.now();
                } finally {
                    flushLock.unlock();
                }
            }
        } catch (Exception e) {
            logger.severe("Error during scheduled flush: " + e.getMessage());
        }
    }
    
    /**
     * 刷新当前活跃的segment到磁盘
     * @return 是否成功刷新
     */
    public boolean flushActiveSegment() {
        try {
            if (flushLock.tryLock()) {
                try {
                    if (activeSegment.getDocCount() == 0) {
                        logger.info("No documents to flush in active segment");
                        return true;
                    }
                    
                    logger.info("Flushing active segment: " + activeSegment.getName() + " with " + activeSegment.getDocCount() + " documents");
                    boolean result = activeSegment.flush(segmentWriter);
                    
                    if (result) {
                        // 清空事务日志（因为数据已经持久化）
                        translog.clear();
                        
                        // 重置大小估计
                        estimatedSizeBytes.set(0);
                        
                        lastFlushTime = Instant.now();
                    }
                    
                    return result;
                } finally {
                    flushLock.unlock();
                }
            }
            return false;
        } catch (Exception e) {
            logger.severe("Failed to flush active segment: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * 刷新所有未刷盘的segment到磁盘
     * @return 是否全部成功刷新
     */
    public boolean flushAll() {
        try {
            if (flushLock.tryLock()) {
                try {
                    logger.info("Starting full flush operation for index: " + name);
                    
                    boolean allSuccessful = true;
                    
                    // 刷新活跃segment
                    if (!flushActiveSegment()) {
                        allSuccessful = false;
                    }
                    
                    // 强制刷新事务日志到磁盘（确保WAL的持久性）
                    try {
                        translog.flush();
                    } catch (Exception e) {
                        logger.severe("Failed to flush translog: " + e.getMessage());
                        allSuccessful = false;
                    }
                    
                    logger.info("All segments flushed to disk");
                    return allSuccessful;
                } finally {
                    flushLock.unlock();
                }
            }
            return false;
        } catch (Exception e) {
            logger.severe("Failed to perform full flush: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * 手动触发刷新操作（将内存数据变为可搜索状态）
     */
    public void refresh() {
        scheduledRefresh();
    }
    
    /**
     * 手动触发flush操作（将数据持久化到磁盘）
     */
    public void flush() {
        flushAll();
    }
    
    /**
     * 关闭索引，确保所有数据持久化
     */
    public void close() {
        try {
            logger.info("Closing index: " + name);
            
            // 关闭定时任务
            if (scheduler != null) {
                scheduler.shutdown();
                if (!scheduler.awaitTermination(5, TimeUnit.SECONDS)) {
                    scheduler.shutdownNow();
                }
            }
            
            // 先刷新所有数据
            flushAll();
            
            // 关闭事务日志
            if (translog != null) {
                translog.close();
            }
            
            logger.info("Index closed successfully: " + name);
        } catch (Exception e) {
            logger.severe("Error closing index: " + e.getMessage());
        }
    }
    
    /**
     * 获取索引统计信息
     */
    public Map<String, Object> getStats() {
        Map<String, Object> stats = new HashMap<>();
        stats.put("index_name", name);
        stats.put("segment_count", segments.size());
        
        int totalDocs = 0;
        for (Segment segment : segments) {
            totalDocs += segment.getDocCount();
        }
        totalDocs += activeSegment.getDocCount();
        
        stats.put("total_docs", totalDocs);
        stats.put("estimated_size_bytes", estimatedSizeBytes.get());
        stats.put("translog_size_bytes", translog.getSizeInBytes());
        stats.put("last_refresh_time", lastRefreshTime);
        stats.put("last_flush_time", lastFlushTime);
        
        return stats;
    }
    
    /**
     * 获取所有Segment
     * @return Segment列表
     */
    public List<Segment> getSegments() {
        return Collections.unmodifiableList(segments);
    }
    
    @Override
    public String toString() {
        return "Index{" +
                "name='" + name + '\'' +
                ", docCount=" + getDocCount() +
                ", segmentCount=" + getSegmentCount() +
                '}';
    }
}