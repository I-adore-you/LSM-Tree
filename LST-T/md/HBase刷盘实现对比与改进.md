# HBase 刷盘实现对比与改进建议

## HBase 的实现方式

### 核心机制：双 MemStore + 快照

HBase 使用了**双 MemStore 机制**来解决刷盘时的并发写入问题：

```
┌─────────────────────────────────────────────────┐
│              HBase 刷盘机制                      │
│                                                 │
│  写入时：                                        │
│  ┌──────────────┐                              │
│  │ Active MemStore │ ← 当前写入的MemStore      │
│  └──────────────┘                              │
│                                                 │
│  刷盘时：                                        │
│  ┌──────────────┐    ┌──────────────┐        │
│  │Immutable     │    │ Active        │        │
│  │MemStore      │    │ MemStore      │        │
│  │(快照)        │    │ (新创建)       │        │
│  └──────┬───────┘    └──────────────┘        │
│         │                                      │
│         ▼                                      │
│  异步刷盘到HFile                                │
└─────────────────────────────────────────────────┘
```

### HBase 刷盘流程

```
1. MemStore满了，触发刷盘
   ↓
2. 创建当前MemStore的快照（Immutable MemStore）
   ↓
3. 创建新的MemStore（Active MemStore）
   ↓
4. 新的写入操作重定向到新的Active MemStore
   ↓
5. 后台异步刷盘Immutable MemStore到HFile
   ↓
6. 刷盘完成后，清空Immutable MemStore
```

### 关键优势

1. **不阻塞写入**：新写入立即切换到新的MemStore
2. **并发安全**：快照是不可变的，刷盘不影响新写入
3. **异步刷盘**：刷盘在后台线程执行，不阻塞主流程

## 当前实现 vs HBase 实现

### 当前实现

```java
public synchronized void put(String key, String value) {
    // 1. 写入WAL
    wal.put(key, value);
    
    // 2. 写入MemTable
    memTable.put(key, value);
    
    // 3. 如果满了，同步刷盘（阻塞）
    if (memTable.isFull()) {
        flushMemTable();  // 同步执行，阻塞所有写入
    }
}

private void flushMemTable() {
    // 1. 获取快照
    snapshot = memTable.getSnapshot();
    
    // 2. 刷盘（耗时操作，阻塞）
    SSTable newSSTable = flushToDisk(snapshot);
    
    // 3. 清空MemTable
    memTable.clear();
}
```

**问题：**
- ❌ 刷盘期间阻塞所有写入操作
- ❌ 同步执行，影响写入性能
- ❌ 高并发场景下延迟高

### HBase 实现（理想方式）

```java
public void put(String key, String value) {
    // 1. 写入WAL
    wal.put(key, value);
    
    // 2. 写入当前Active MemStore
    activeMemStore.put(key, value);
    
    // 3. 如果满了，切换MemStore（快速操作）
    if (activeMemStore.isFull()) {
        switchMemStore();  // 快速切换，不阻塞
    }
}

private void switchMemStore() {
    // 1. 将当前MemStore标记为Immutable
    immutableMemStore = activeMemStore;
    
    // 2. 创建新的Active MemStore
    activeMemStore = new MemStore();
    
    // 3. 异步刷盘Immutable MemStore（不阻塞）
    asyncFlush(immutableMemStore);
}
```

**优势：**
- ✅ 不阻塞写入操作
- ✅ 异步刷盘，性能好
- ✅ 高并发场景下延迟低

## 改进方案：参考 HBase 实现

### 方案1：双 MemTable 机制（推荐）

```java
public class SimpleLSMTree {
    private MemTable activeMemTable;      // 当前写入的MemTable
    private MemTable immutableMemTable;    // 正在刷盘的MemTable
    private final Object memTableLock = new Object();
    
    public void put(String key, String value) throws IOException {
        // 1. 写入WAL
        wal.put(key, value);
        
        // 2. 写入当前Active MemTable
        MemTable currentMemTable;
        synchronized (memTableLock) {
            currentMemTable = activeMemTable;
            currentMemTable.put(key, value);
            
            // 3. 如果满了，切换MemTable
            if (currentMemTable.isFull()) {
                switchMemTable();
            }
        }
    }
    
    private void switchMemTable() {
        // 1. 将当前MemTable标记为Immutable
        immutableMemTable = activeMemTable;
        
        // 2. 创建新的Active MemTable
        activeMemTable = new MemTable(config.getMemTableThreshold());
        
        // 3. 异步刷盘Immutable MemTable
        asyncFlushMemTable(immutableMemTable);
    }
    
    private void asyncFlushMemTable(MemTable memTable) {
        // 在后台线程执行刷盘
        executorService.submit(() -> {
            try {
                flushMemTableToDisk(memTable);
            } catch (IOException e) {
                logger.error("Failed to flush MemTable", e);
                // 处理错误：可能需要重试或告警
            }
        });
    }
    
    private void flushMemTableToDisk(MemTable memTable) throws IOException {
        // 1. 获取快照
        ConcurrentSkipListMap<String, KeyValue> snapshot = memTable.getSnapshot();
        
        // 2. 刷盘到SSTable
        SSTable newSSTable = SSTable.flushFromMemTableSnapshot(
            snapshot, 
            config.getDataDir() + "/sstable"
        );
        
        // 3. 添加到SSTable列表
        synchronized (ssTables) {
            ssTables.add(0, newSSTable);
        }
        
        // 4. 清空WAL（如果这是最后一个Immutable MemTable）
        // 注意：需要确保所有MemTable都已刷盘
        wal.clear();
        
        // 5. 检查是否需要压缩
        checkAndTriggerCompaction();
    }
}
```

### 方案2：使用读写锁

```java
public class SimpleLSMTree {
    private final ReadWriteLock lock = new ReentrantReadWriteLock();
    private MemTable memTable;
    
    public void put(String key, String value) throws IOException {
        lock.writeLock().lock();
        try {
            wal.put(key, value);
            memTable.put(key, value);
            
            if (memTable.isFull()) {
                // 切换MemTable（快速操作）
                MemTable oldMemTable = memTable;
                memTable = new MemTable(threshold);
                
                // 释放写锁，允许新的写入
                lock.writeLock().unlock();
                
                try {
                    // 异步刷盘（不持有锁）
                    asyncFlush(oldMemTable);
                } finally {
                    // 重新获取锁（如果需要）
                    lock.writeLock().lock();
                }
            }
        } finally {
            lock.writeLock().unlock();
        }
    }
    
    public String get(String key) throws IOException {
        lock.readLock().lock();  // 读取可以使用读锁
        try {
            // 读取操作
        } finally {
            lock.readLock().unlock();
        }
    }
}
```

### 方案3：使用队列缓冲（类似Kafka）

```java
public class SimpleLSMTree {
    private final BlockingQueue<KeyValue> writeQueue = new LinkedBlockingQueue<>();
    private MemTable memTable;
    private volatile boolean flushing = false;
    
    public void put(String key, String value) throws IOException {
        // 1. 写入WAL
        wal.put(key, value);
        
        // 2. 写入队列（非阻塞）
        writeQueue.offer(new KeyValue(key, value, System.currentTimeMillis()));
        
        // 3. 检查是否需要刷盘
        if (memTable.isFull() && !flushing) {
            triggerFlush();
        }
    }
    
    private void triggerFlush() {
        flushing = true;
        
        // 异步刷盘
        executorService.submit(() -> {
            try {
                // 1. 获取快照
                snapshot = memTable.getSnapshot();
                
                // 2. 创建新MemTable
                memTable = new MemTable(threshold);
                
                // 3. 刷盘
                flushToDisk(snapshot);
                
                // 4. 处理队列中积累的数据
                processWriteQueue();
            } finally {
                flushing = false;
            }
        });
    }
}
```

## 完整改进实现（推荐方案1）

### 改进后的 SimpleLSMTree

```java
package com.ego.lstt.lst;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.ConcurrentSkipListMap;

public class SimpleLSMTree {
    private static final Logger logger = LoggerFactory.getLogger(SimpleLSMTree.class);
    
    // 双MemTable机制
    private volatile MemTable activeMemTable;
    private volatile MemTable immutableMemTable;
    private final Object memTableLock = new Object();
    
    private final List<SSTable> ssTables;
    private final LSMConfig config;
    private final WAL wal;
    
    // 异步刷盘线程池
    private final ExecutorService flushExecutor;
    private final CountDownLatch flushLatch = new CountDownLatch(0);
    
    public SimpleLSMTree(LSMConfig config) throws IOException {
        this.config = config;
        this.activeMemTable = new MemTable(config.getMemTableThreshold());
        this.ssTables = new ArrayList<>();
        
        // 创建单线程执行器用于刷盘
        this.flushExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "LSM-Flush-Thread");
            t.setDaemon(true);
            return t;
        });
        
        // 确保数据目录存在
        File dir = new File(config.getDataDir());
        if (!dir.exists()) {
            dir.mkdirs();
        }
        
        // 初始化WAL
        String walPath = config.getDataDir() + "/wal.log";
        this.wal = new WAL(walPath);
        
        // 从WAL恢复
        try {
            WAL.recoverFromWAL(walPath, activeMemTable);
        } catch (IOException e) {
            logger.warn("Failed to recover from WAL: {}", e.getMessage());
        }
    }
    
    public void put(String key, String value) throws IOException {
        // 1. 写入WAL
        wal.put(key, value);
        
        // 2. 写入当前Active MemTable
        MemTable currentMemTable;
        synchronized (memTableLock) {
            currentMemTable = activeMemTable;
            currentMemTable.put(key, value);
            
            // 3. 如果满了，切换MemTable（快速操作，不阻塞）
            if (currentMemTable.isFull()) {
                switchMemTable();
            }
        }
    }
    
    private void switchMemTable() {
        synchronized (memTableLock) {
            // 1. 将当前MemTable标记为Immutable
            immutableMemTable = activeMemTable;
            
            // 2. 创建新的Active MemTable
            activeMemTable = new MemTable(config.getMemTableThreshold());
            
            logger.info("Switched MemTable. Immutable MemTable size: {}", 
                immutableMemTable.getSnapshot().size());
        }
        
        // 3. 异步刷盘Immutable MemTable（不阻塞）
        asyncFlushMemTable(immutableMemTable);
    }
    
    private void asyncFlushMemTable(MemTable memTable) {
        flushExecutor.submit(() -> {
            try {
                flushMemTableToDisk(memTable);
            } catch (IOException e) {
                logger.error("Failed to flush MemTable", e);
                // 可以添加重试逻辑或告警
            }
        });
    }
    
    private void flushMemTableToDisk(MemTable memTable) throws IOException {
        logger.info("Starting to flush MemTable to disk...");
        
        // 1. 获取快照
        ConcurrentSkipListMap<String, KeyValue> snapshot = memTable.getSnapshot();
        
        // 2. 刷盘到SSTable
        SSTable newSSTable = SSTable.flushFromMemTableSnapshot(
            snapshot, 
            config.getDataDir() + "/sstable"
        );
        
        // 3. 添加到SSTable列表
        synchronized (ssTables) {
            ssTables.add(0, newSSTable);
        }
        
        logger.info("Flushed MemTable to SSTable: {}", newSSTable.getFile().getName());
        
        // 4. 清空WAL（简化处理，实际应该更复杂）
        // 注意：需要确保所有Immutable MemTable都已刷盘
        wal.clear();
        
        // 5. 检查是否需要压缩
        checkAndTriggerCompaction();
    }
    
    private void checkAndTriggerCompaction() {
        synchronized (ssTables) {
            if (ssTables.size() > config.getCompactionThreshold()) {
                logger.info("Too many SSTables ({}), triggering compaction...", ssTables.size());
                List<SSTable> toCompact = new ArrayList<>(
                    ssTables.subList(config.getCompactionThreshold() - 1, ssTables.size()));
                
                // 异步压缩
                flushExecutor.submit(() -> {
                    try {
                        SSTable compactedSSTable = CompactionManager.performCompaction(
                            toCompact, 
                            config.getDataDir() + "/compacted_sstable"
                        );
                        
                        synchronized (ssTables) {
                            ssTables.removeAll(toCompact);
                            ssTables.add(compactedSSTable);
                        }
                        
                        logger.info("Compaction completed. New SSTable: {}", 
                            compactedSSTable.getFile().getName());
                    } catch (IOException e) {
                        logger.error("Compaction failed", e);
                    }
                });
            }
        }
    }
    
    public String get(String key) throws IOException {
        // 1. 先在Active MemTable中查找
        MemTable currentActive = activeMemTable;
        String value = currentActive.get(key);
        if (value != null) {
            return value;
        }
        
        // 2. 在Immutable MemTable中查找（如果存在）
        MemTable currentImmutable = immutableMemTable;
        if (currentImmutable != null) {
            value = currentImmutable.get(key);
            if (value != null) {
                return value;
            }
        }
        
        // 3. 在SSTable中查找
        synchronized (ssTables) {
            for (SSTable ssTable : ssTables) {
                value = ssTable.get(key);
                if (value != null) {
                    return value;
                }
            }
        }
        
        return null;
    }
    
    public void close() throws IOException {
        // 等待所有刷盘完成
        flushExecutor.shutdown();
        try {
            if (!flushExecutor.awaitTermination(60, TimeUnit.SECONDS)) {
                flushExecutor.shutdownNow();
            }
        } catch (InterruptedException e) {
            flushExecutor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        
        wal.close();
        logger.info("LSM-Tree closed");
    }
}
```

## 关键改进点

### 1. 双 MemTable 机制
- **Active MemTable**：当前接收写入
- **Immutable MemTable**：正在刷盘的快照

### 2. 快速切换
- 切换MemTable是快速操作（只是引用切换）
- 不阻塞写入操作

### 3. 异步刷盘
- 刷盘在后台线程执行
- 不阻塞主写入流程

### 4. 读取优化
- 先查Active MemTable
- 再查Immutable MemTable
- 最后查SSTable

## 性能对比

| 场景 | 当前实现 | HBase方式（改进后） |
|------|---------|-------------------|
| 写入延迟 | 高（刷盘时阻塞） | 低（不阻塞） |
| 并发写入 | 差（串行化） | 好（并行） |
| 吞吐量 | 低 | 高 |
| 复杂度 | 简单 | 中等 |

## 总结

HBase的实现核心思想：
1. **双MemStore**：一个用于写入，一个用于刷盘
2. **快速切换**：切换是O(1)操作
3. **异步刷盘**：不阻塞写入
4. **快照机制**：保证数据一致性

参考HBase的实现，可以显著提升写入性能和并发能力。

