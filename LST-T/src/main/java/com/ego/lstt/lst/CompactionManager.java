package com.ego.lstt.lst;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.IOException;
import java.util.*;

public class CompactionManager {

    public static void performCompaction(List<SSTable> oldSSTables, String newSSTablePath) throws IOException {
        // 使用TreeMap在内存中按Key归并排序，并自动保留最新时间戳的数据
        TreeMap<String, KeyValue> mergedData = new TreeMap<>();

        for (SSTable ssTable : oldSSTables) {
            // 这里简化处理：读取每个SSTable文件，将数据合并到mergedData中
            // 实际生产环境会使用更高效的外部排序算法，避免内存溢出
            try (BufferedReader reader = new BufferedReader(new FileReader(ssTable.getFile()))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] parts = line.split(",", 3);
                    if (parts.length < 3) continue;
                    String key = parts[0];
                    String value = parts[1];
                    long timestamp = Long.parseLong(parts[2]);
                    KeyValue currentKv = new KeyValue(key, value, timestamp);

                    KeyValue existingKv = mergedData.get(key);
                    // 如果key不存在，或者新数据的时间戳更大，则放入/更新合并后的集合
                    if (existingKv == null || timestamp > existingKv.getTimestamp()) {
                        mergedData.put(key, currentKv);
                    }
                }
            }
        }

        // 将合并后的数据写入新的SSTable文件
        SSTable newSSTable = SSTable.flushFromMemTableSnapshot(mergedData, newSSTablePath);

        // 新文件生成后，可以删除旧的SSTable文件 (此处省略删除逻辑)
        System.out.println("Compaction completed. New SSTable: " + newSSTable.getFile().getName());
    }
}
