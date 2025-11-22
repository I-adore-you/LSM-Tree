package com.ego.lstt.lst;

import java.io.*;
import java.util.Map;
import java.util.TreeMap;

public class SSTable {
    private final File file;

    public SSTable(File file) {
        this.file = file;
    }

    // 将一个内存表的快照刷写到磁盘，形成SSTable文件
    public static SSTable flushFromMemTableSnapshot(Map<String, KeyValue> snapshot, String baseFilename) throws IOException {
        File sstFile = new File(baseFilename + "_" + System.currentTimeMillis() + ".sst");
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(sstFile))) {
            for (KeyValue kv : snapshot.values()) {
                // 简化格式: key,value,timestamp
                writer.write(kv.getKey() + "," + kv.getValue() + "," + kv.getTimestamp());
                writer.newLine();
            }
        }
        return new SSTable(sstFile);
    }

    // 从SSTable中查找一个键（这是一个低效的线性扫描示例，实际会使用索引和布隆过滤器优化）
    public String get(String key) throws IOException {
        try (BufferedReader reader = new BufferedReader(new FileReader(this.file))) {
            String line;
            String latestValue = null;
            long latestTimestamp = -1;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split(",", 3);
                if (parts.length < 3) continue;
                if (parts[0].equals(key)) {
                    long ts = Long.parseLong(parts[2]);
                    if (ts > latestTimestamp) { // 保留时间戳最新的值
                        latestTimestamp = ts;
                        latestValue = parts[1];
                    }
                }
            }
            return latestValue;
        }
    }

    public File getFile() {
        return file;
    }
}
