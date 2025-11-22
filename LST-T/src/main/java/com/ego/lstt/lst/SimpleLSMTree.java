package com.ego.lstt.lst;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentSkipListMap;

public class SimpleLSMTree {
    private static final Logger logger = LoggerFactory.getLogger(SimpleLSMTree.class);
    
    private final MemTable memTable;
    private final List<SSTable> ssTables;
    private final LSMConfig config;
    private final WAL wal;

    public SimpleLSMTree(LSMConfig config) throws IOException {
        this.config = config;
        this.memTable = new MemTable(config.getMemTableThreshold());
        this.ssTables = new ArrayList<>();
        
        // 确保数据目录存在
        File dir = new File(config.getDataDir());
        if (!dir.exists()) {
            dir.mkdirs();
            logger.info("Created data directory: {}", config.getDataDir());
        }
        
        // 初始化WAL
        String walPath = config.getDataDir() + "/wal.log";
        this.wal = new WAL(walPath);
        
        // 从WAL恢复数据（如果存在）
        try {
            WAL.recoverFromWAL(walPath, memTable);
            logger.info("Recovered data from WAL");
        } catch (IOException e) {
            logger.warn("Failed to recover from WAL: {}", e.getMessage());
        }
        
        // 初始化时应加载磁盘上已存在的SSTable (此处简化)
        logger.info("LSM-Tree initialized with config: memTableThreshold={}, dataDir={}", 
                config.getMemTableThreshold(), config.getDataDir());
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

    // 添加同步保护，确保线程安全
    public synchronized void put(String key, String value) throws IOException {
        try {
            // 1. 先写入WAL
            wal.put(key, value);

            // 2. 写入MemTable
            memTable.put(key, value);

            // 3. 检查MemTable是否已满，满则刷盘
            if (memTable.isFull()) {
                flushMemTable();
            }
        } catch (IOException e) {
            logger.error("Error writing key: {}", key, e);
            throw e;
        }
    }

    // 删除操作
    public synchronized void delete(String key) throws IOException {
        try {
            // 1. 先写入WAL
            wal.delete(key);

            // 2. 在MemTable中添加删除标记
            memTable.delete(key);

            // 3. 如果MemTable满了，刷盘
            if (memTable.isFull()) {
                flushMemTable();
            }
        } catch (IOException e) {
            logger.error("Error deleting key: {}", key, e);
            throw e;
        }
    }

    // 将MemTable刷写到磁盘
    private void flushMemTable() throws IOException {
        logger.info("MemTable is full, flushing to disk...");
        try {
            // 获取当前MemTable的快照
            ConcurrentSkipListMap<String, KeyValue> snapshot = memTable.getSnapshot();
            // 将快照刷写到磁盘，形成新的SSTable
            SSTable newSSTable = SSTable.flushFromMemTableSnapshot(snapshot, config.getDataDir() + "/sstable");
            ssTables.add(0, newSSTable); // 新的SSTable放在列表开头
            logger.info("Flushed MemTable to SSTable: {}", newSSTable.getFile().getName());
            
            // 清空当前MemTable，准备接收新数据
            memTable.clear();
            
            // 清空WAL日志（数据已经持久化到SSTable）
            wal.clear();
            logger.info("Cleared WAL after flush");

            // 检查SSTable数量，触发压缩
            if (ssTables.size() > config.getCompactionThreshold()) {
                logger.info("Too many SSTables ({}), triggering compaction...", ssTables.size());
                // 例如，将最旧的几个SSTable合并成一个新的
                List<SSTable> toCompact = new ArrayList<>(
                        ssTables.subList(config.getCompactionThreshold() - 1, ssTables.size()));
                SSTable compactedSSTable = CompactionManager.performCompaction(toCompact, 
                        config.getDataDir() + "/compacted_sstable");
                
                // 移除旧的SSTable，添加新的压缩后的SSTable
                ssTables.removeAll(toCompact);
                ssTables.add(compactedSSTable);
                logger.info("Compaction completed. New SSTable: {}", compactedSSTable.getFile().getName());
            }
        } catch (IOException e) {
            logger.error("Error flushing MemTable to disk", e);
            throw e;
        }
    }

    public synchronized String get(String key) throws IOException {
        try {
            // 1. 先在MemTable中查找
            ConcurrentSkipListMap<String, KeyValue> snapshot = memTable.getSnapshot();
            if (snapshot.containsKey(key)) {
                KeyValue kv = snapshot.get(key);
                if (kv.isDeleted()) {
                    return null; // 已删除
                }
                return kv.getValue(); // 返回实际值
            }

            // 2. 如果MemTable中没有，则从新的到旧的依次查找SSTable
            // 布隆过滤器已经在SSTable.get()内部使用，可以快速过滤不存在的key
            for (SSTable ssTable : ssTables) {
                String value = ssTable.get(key);
                if (value != null) {
                    return value;
                }
                // 如果SSTable返回null，可能是key不存在或已删除
                // 由于使用了布隆过滤器，如果返回null，很可能是真的不存在
            }
            return null; // 未找到
        } catch (IOException e) {
            logger.error("Error reading key: {}", key, e);
            throw e;
        }
    }
    
    /**
     * 关闭LSM-Tree，清理资源
     */
    public synchronized void close() throws IOException {
        try {
            wal.close();
            logger.info("LSM-Tree closed");
        } catch (IOException e) {
            logger.error("Error closing LSM-Tree", e);
            throw e;
        }
    }
}
