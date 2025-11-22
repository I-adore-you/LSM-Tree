package com.ego.lstt.lst;

import java.util.concurrent.ConcurrentSkipListMap;

public class MemTable {
    private final ConcurrentSkipListMap<String, KeyValue> skipListMap;
    private final long maxSize;
    private volatile long currentSize;

    public MemTable(long maxSize) {
        this.skipListMap = new ConcurrentSkipListMap<>();
        this.maxSize = maxSize;
        this.currentSize = 0;
    }

    public void put(String key, String value) {
        KeyValue kv = new KeyValue(key, value, System.currentTimeMillis());
        // 计算新数据大小并更新当前内存表大小
        // 注意：这是一个简化的计算，实际中需要考虑对象开销等
        long newEntrySize = key.getBytes().length + value.getBytes().length;
        synchronized (this) {
            // 如果键已存在，需要先减去旧值的大小
            if (skipListMap.containsKey(key)) {
                KeyValue oldKv = skipListMap.get(key);
                long oldValueSize = oldKv.getValue().getBytes().length;
                newEntrySize -= oldValueSize; // 新条目大小需扣除被覆盖的旧值大小
            }
            skipListMap.put(key, kv);
            currentSize += newEntrySize;
        }
    }

    public String get(String key) {
        KeyValue kv = skipListMap.get(key);
        return (kv != null) ? kv.getValue() : null;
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
