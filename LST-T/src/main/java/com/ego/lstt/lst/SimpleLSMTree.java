package com.ego.lstt.lst;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.atomic.AtomicInteger;

public class SimpleLSMTree {
    // 使用简单的日志工具类替换SLF4J
    
    // 双MemTable机制（参考HBase实现）
    private volatile MemTable activeMemTable;      // 当前接收写入的MemTable
    private volatile MemTable immutableMemTable;   // 正在刷盘的MemTable（快照）
    private final Object memTableLock = new Object(); // MemTable切换的锁
    
    private final List<SSTable> ssTables;
    private final Object ssTablesLock = new Object(); // SSTable列表的锁
    private final LSMConfig config;
    private final WAL wal;
    
    // 异步刷盘线程池
    private final ExecutorService flushExecutor;
    private final AtomicInteger pendingFlushes = new AtomicInteger(0); // 待刷盘的MemTable数量

    public SimpleLSMTree(LSMConfig config) throws IOException {
        this.config = config;
        this.activeMemTable = new MemTable(config.getMemTableThreshold());
        this.immutableMemTable = null;
        this.ssTables = new ArrayList<>();
        
        // 创建单线程执行器用于刷盘（确保刷盘顺序）
        this.flushExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "LSM-Flush-Thread");
            t.setDaemon(true);
            return t;
        });
        
        // 确保数据目录存在
        File dir = new File(config.getDataDir());
        if (!dir.exists()) {
            dir.mkdirs();
            SimpleLogger.info("Created data directory: " + config.getDataDir());
        }
        
        // 初始化WAL
        String walPath = config.getDataDir() + "/wal.log";
        this.wal = new WAL(walPath);
        
        // 从WAL恢复数据（如果存在）
        try {
            WAL.recoverFromWAL(walPath, activeMemTable);
            SimpleLogger.info("Recovered data from WAL");
        } catch (IOException e) {
            SimpleLogger.warn("Failed to recover from WAL: " + e.getMessage());
        }
        
        // 初始化时应加载磁盘上已存在的SSTable (此处简化)
        SimpleLogger.info("LSM-Tree initialized with HBase-style double MemTable. memTableThreshold=" + 
                config.getMemTableThreshold() + ", dataDir=" + config.getDataDir());
    }

    // 兼容旧构造函数
    public SimpleLSMTree(long memTableThreshold, String dataDir) throws IOException {
        this(createSimpleConfig(memTableThreshold, dataDir));
    }
    
    private static LSMConfig createSimpleConfig(long memTableThreshold, String dataDir) {
        return new LSMConfig() {
            @Override
            public long getMemTableThreshold() {
                return memTableThreshold;
            }
            @Override
            public String getDataDir() {
                return dataDir;
            }
            @Override
            public int getCompactionThreshold() {
                return 3;
            }
            @Override
            public int getSparseIndexInterval() {
                return 10;
            }
            @Override
            public double getBloomFilterFalsePositiveRate() {
                return 0.01;
            }
        };
    }

    // 写入操作（参考HBase实现：快速切换MemTable，不阻塞写入）
    public void put(String key, String value) throws IOException {
        try {
            // 1. 先写入WAL
            wal.put(key, value);

            // 2. 写入当前Active MemTable
            MemTable currentMemTable;
            synchronized (memTableLock) {
                currentMemTable = activeMemTable;
                currentMemTable.put(key, value);

                // 3. 如果满了，快速切换xMemTable（不阻塞）
                if (currentMemTable.isFull()) {
                    switchMemTable();
                }
            }
        } catch (IOException e) {
            SimpleLogger.error("Error writing key: " + key, e);
            throw e;
        }
    }
    
    /**
     * 切换MemTable（参考HBase实现）
     * 快速操作，不阻塞写入
     */
    private void switchMemTable() {
        synchronized (memTableLock) {
            // 如果已经有Immutable MemTable在刷盘，等待一下
            // 注意：实际生产环境应该使用更复杂的策略
            if (immutableMemTable != null) {
                SimpleLogger.warn("Previous immutable MemTable is still flushing, but active MemTable is full. " +
                        "This may cause memory pressure.");
            }
            
            // 1. 将当前Active MemTable标记为Immutable
            immutableMemTable = activeMemTable;
            
            // 2. 创建新的Active MemTable
            activeMemTable = new MemTable(config.getMemTableThreshold());
            
            // 3. 增加待刷盘计数
            pendingFlushes.incrementAndGet();
            
            SimpleLogger.info("Switched MemTable. Immutable MemTable size: " + 
                    immutableMemTable.getSnapshot().size());
        }
        
        // 4. 异步刷盘Immutable MemTable（不阻塞）
        asyncFlushMemTable(immutableMemTable);
    }
    
    /**
     * 异步刷盘MemTable（参考HBase实现）
     */
    private void asyncFlushMemTable(MemTable memTable) {
        flushExecutor.submit(() -> {
            try {
                flushMemTableToDisk(memTable);
            } catch (IOException e) {
                SimpleLogger.error("Failed to flush MemTable", e);
                // 可以添加重试逻辑或告警
            } finally {
                // 减少待刷盘计数
                pendingFlushes.decrementAndGet();
            }
        });
    }
    
    /**
     * 将MemTable刷写到磁盘
     */
    private void flushMemTableToDisk(MemTable memTable) throws IOException {
        SimpleLogger.info("Starting to flush MemTable to disk...");
        
        // 1. 获取快照
        ConcurrentSkipListMap<String, KeyValue> snapshot = memTable.getSnapshot();
        
        // 2. 刷盘到SSTable
        SSTable newSSTable = SSTable.flushFromMemTableSnapshot(
                snapshot, 
                config.getDataDir() + "/sstable"
        );
        
        // 3. 添加到SSTable列表
        synchronized (ssTablesLock) {
            ssTables.add(0, newSSTable);
        }
        
        SimpleLogger.info("Flushed MemTable to SSTable: " + newSSTable.getFile().getName());
        
        // 4. 清空Immutable MemTable引用（简化处理）
        // 注意：实际应该更仔细地管理，确保所有Immutable MemTable都已刷盘
        synchronized (memTableLock) {
            if (immutableMemTable == memTable) {
                immutableMemTable = null;
            }
        }
        
        // 5. 检查是否需要压缩
        checkAndTriggerCompaction();
    }

    // 删除操作（参考HBase实现）
    public void delete(String key) throws IOException {
        try {
            // 1. 先写入WAL
            wal.delete(key);

            // 2. 在Active MemTable中添加删除标记
            MemTable currentMemTable;
            synchronized (memTableLock) {
                currentMemTable = activeMemTable;
                currentMemTable.delete(key);

                // 3. 如果满了，快速切换MemTable
                if (currentMemTable.isFull()) {
                    switchMemTable();
                }
            }
        } catch (IOException e) {
            SimpleLogger.error("Error deleting key: " + key, e);
            throw e;
        }
    }

    /**
     * 检查并触发压缩（参考HBase实现）
     */
    private void checkAndTriggerCompaction() {
        synchronized (ssTablesLock) {
            if (ssTables.size() > config.getCompactionThreshold()) {
                SimpleLogger.info("Too many SSTables (" + ssTables.size() + "), triggering compaction...");
                // 例如，将最旧的几个SSTable合并成一个新的
                List<SSTable> toCompact = new ArrayList<>(
                        ssTables.subList(config.getCompactionThreshold() - 1, ssTables.size()));
                
                // 异步压缩（不阻塞刷盘）
                flushExecutor.submit(() -> {
                    try {
                        SSTable compactedSSTable = CompactionManager.performCompaction(
                                toCompact, 
                                config.getDataDir() + "/compacted_sstable"
                        );
                        
                        synchronized (ssTablesLock) {
                            ssTables.removeAll(toCompact);
                            ssTables.add(compactedSSTable);
                        }
                        
                        SimpleLogger.info("Compaction completed. New SSTable: " + 
                                compactedSSTable.getFile().getName());
                    } catch (IOException e) {
                        SimpleLogger.error("Compaction failed", e);
                    }
                });
            }
        }
    }

    // 读取操作（参考HBase实现：先查Active，再查Immutable，最后查SSTable）
    public String get(String key) throws IOException {
        try {
            // 1. 先在Active MemTable中查找
            MemTable currentActive = activeMemTable;
            String value = currentActive.get(key);
            if (value != null) {
                return value;
            }
            
            // 检查Active MemTable中是否有删除标记
            ConcurrentSkipListMap<String, KeyValue> activeSnapshot = currentActive.getSnapshot();
            if (activeSnapshot.containsKey(key)) {
                KeyValue kv = activeSnapshot.get(key);
                if (kv.isDeleted()) {
                    return null; // 已删除
                }
            }

            // 2. 在Immutable MemTable中查找（如果存在）
            MemTable currentImmutable = immutableMemTable;
            if (currentImmutable != null) {
                value = currentImmutable.get(key);
                if (value != null) {
                    return value;
                }
                
                // 检查Immutable MemTable中是否有删除标记
                ConcurrentSkipListMap<String, KeyValue> immutableSnapshot = currentImmutable.getSnapshot();
                if (immutableSnapshot.containsKey(key)) {
                    KeyValue kv = immutableSnapshot.get(key);
                    if (kv.isDeleted()) {
                        return null; // 已删除
                    }
                }
            }

            // 3. 在SSTable中查找（从新到旧）
            // 布隆过滤器已经在SSTable.get()内部使用，可以快速过滤不存在的key
            synchronized (ssTablesLock) {
                for (SSTable ssTable : ssTables) {
                    value = ssTable.get(key);
                    if (value != null) {
                        return value;
                    }
                }
            }
            
            return null; // 未找到
        } catch (IOException e) {
            SimpleLogger.error("Error reading key: " + key, e);
            throw e;
        }
    }
    
    /**
     * 关闭LSM-Tree，清理资源（参考HBase实现）
     * 等待所有刷盘操作完成
     */
    public void close() throws IOException {
        try {
            SimpleLogger.info("Closing LSM-Tree, waiting for pending flushes...");
            
            // 1. 如果有Immutable MemTable，需要刷盘
            MemTable finalImmutable;
            synchronized (memTableLock) {
                finalImmutable = immutableMemTable;
                if (finalImmutable != null) {
                    SimpleLogger.info("Flushing final immutable MemTable before close...");
                    flushMemTableToDisk(finalImmutable);
                }
            }
            
            // 2. 如果有Active MemTable中的数据，也需要刷盘
            MemTable finalActive;
            synchronized (memTableLock) {
                finalActive = activeMemTable;
                if (finalActive.getSnapshot().size() > 0) {
                    SimpleLogger.info("Flushing active MemTable before close...");
                    flushMemTableToDisk(finalActive);
                }
            }
            
            // 3. 等待所有刷盘任务完成
            flushExecutor.shutdown();
            try {
                if (!flushExecutor.awaitTermination(60, TimeUnit.SECONDS)) {
                    SimpleLogger.warn("Flush executor did not terminate in time, forcing shutdown...");
                    flushExecutor.shutdownNow();
                    if (!flushExecutor.awaitTermination(10, TimeUnit.SECONDS)) {
                        SimpleLogger.error("Flush executor did not terminate");
                    }
                }
            } catch (InterruptedException e) {
                flushExecutor.shutdownNow();
                Thread.currentThread().interrupt();
            }
            
            // 4. 关闭WAL
            wal.close();
            SimpleLogger.info("LSM-Tree closed successfully");
        } catch (IOException e) {
            SimpleLogger.error("Error closing LSM-Tree", e);
            throw e;
        }
    }
}
