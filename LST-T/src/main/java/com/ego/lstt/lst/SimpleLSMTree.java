package com.ego.lstt.lst;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentSkipListMap;

public class SimpleLSMTree {
    private final MemTable memTable;
    private final List<SSTable> ssTables;
    private final long memTableThreshold;
    private final String dataDir;

    public SimpleLSMTree(long memTableThreshold, String dataDir) {
        this.memTableThreshold = memTableThreshold;
        this.dataDir = dataDir;
        this.memTable = new MemTable(memTableThreshold);
        this.ssTables = new ArrayList<>();
        // 初始化时应加载磁盘上已存在的SSTable (此处简化)
    }

    public void put(String key, String value) throws IOException {
        // 1. 先写入WAL (此处为简化，暂未实现)
        // writeToWAL(key, value);

        // 2. 写入MemTable
        memTable.put(key, value);

        // 3. 检查MemTable是否已满，满则刷盘
        if (memTable.isFull()) {
            System.out.println("MemTable is full, flushing to disk...");
            // 获取当前MemTable的快照
            ConcurrentSkipListMap<String, KeyValue> snapshot = memTable.getSnapshot();
            // 将快照刷写到磁盘，形成新的SSTable
            SSTable newSSTable = SSTable.flushFromMemTableSnapshot(snapshot, dataDir + "/sstable");
            ssTables.add(0, newSSTable); // 新的SSTable放在列表开头
            // 清空当前MemTable，准备接收新数据
            memTable.clear();
            // 可以在此处清理旧的WAL日志 (简化)

            // 4. 检查SSTable数量，触发压缩 (简单的触发条件)
            if (ssTables.size() > 3) {
                System.out.println("Too many SSTables, triggering compaction...");
                // 例如，将最旧的几个SSTable合并成一个新的
                List<SSTable> toCompact = new ArrayList<>(ssTables.subList(2, ssTables.size()));
                CompactionManager.performCompaction(toCompact, dataDir + "/compacted_sstable");
                // 压缩后，用新的SSTable替换旧的 (此处简化了文件管理和替换逻辑)
            }
        }
    }

    public String get(String key) throws IOException {
        // 1. 先在MemTable中查找
        String value = memTable.get(key);
        if (value != null) {
            return value;
        }

        // 2. 如果MemTable中没有，则从新的到旧的依次查找SSTable
        for (SSTable ssTable : ssTables) {
            value = ssTable.get(key);
            if (value != null) {
                return value;
            }
        }
        return null; // 未找到
    }
}
