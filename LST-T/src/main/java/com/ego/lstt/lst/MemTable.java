package com.ego.lstt.lst;

import java.util.concurrent.ConcurrentSkipListMap;

public class MemTable {
    private final ConcurrentSkipListMap<String, KeyValue> skipListMap;
    private final long maxSize;
    private volatile long currentSize;

    // 估算每个KeyValue对象的开销（简化计算）
    private static final long KV_OVERHEAD = 50; // 对象头、引用等开销

    public MemTable(long maxSize) {
        this.skipListMap = new ConcurrentSkipListMap<>();
        this.maxSize = maxSize;
        this.currentSize = 0;
    }

    public void put(String key, String value) {
        KeyValue kv = new KeyValue(key, value, System.currentTimeMillis());
        updateSize(key, kv);
        skipListMap.put(key, kv);
    }

    // 删除操作：添加删除标记
    public void delete(String key) {
        KeyValue tombstone = KeyValue.createTombstone(key, System.currentTimeMillis());
        updateSize(key, tombstone);
        skipListMap.put(key, tombstone);
    }

    private void updateSize(String key, KeyValue newKv) {
        synchronized (this) {
            long newEntrySize = estimateSize(newKv);
            
            // 如果键已存在，需要先减去旧值的大小
            if (skipListMap.containsKey(key)) {
                KeyValue oldKv = skipListMap.get(key);
                long oldEntrySize = estimateSize(oldKv);
                currentSize -= oldEntrySize;
            }
            
            currentSize += newEntrySize;
        }
    }

    // 更准确地估算大小
    private long estimateSize(KeyValue kv) {
        long keySize = kv.getKey() != null ? kv.getKey().getBytes().length : 0;
        long valueSize = kv.getValue() != null ? kv.getValue().getBytes().length : 0;
        // 加上对象开销和Map中的引用开销
        return keySize + valueSize + KV_OVERHEAD + 8; // 8字节用于Map中的引用
    }

    public String get(String key) {
        KeyValue kv = skipListMap.get(key);
        if (kv == null) {
            return null;
        }
        // 如果是删除标记，返回null
        if (kv.isDeleted()) {
            return null;
        }
        return kv.getValue();
    }

    public boolean isFull() {
        return currentSize >= maxSize;
    }

    // 获取当前内存表的快照，用于刷盘
    public ConcurrentSkipListMap<String, KeyValue> getSnapshot() {
        return new ConcurrentSkipListMap<>(skipListMap);
    }

    // 清空内存表，通常在刷盘后调用
    public void clear() {
        skipListMap.clear();
        currentSize = 0;
    }
}
