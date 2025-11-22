package com.ego.lstt.lst;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.util.*;

public class CompactionManager {
    private static final Logger logger = LoggerFactory.getLogger(CompactionManager.class);

    // 执行压缩，返回新的SSTable，并删除旧的SSTable文件
    public static SSTable performCompaction(List<SSTable> oldSSTables, String newSSTablePath) throws IOException {
        // 使用TreeMap在内存中按Key归并排序，并自动保留最新时间戳的数据
        TreeMap<String, KeyValue> mergedData = new TreeMap<>();

        for (SSTable ssTable : oldSSTables) {
            // 这里简化处理：读取每个SSTable文件，将数据合并到mergedData中
            // 实际生产环境会使用更高效的外部排序算法，避免内存溢出
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(new FileInputStream(ssTable.getFile()), "UTF-8"))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    String[] parts = line.split(",", 4);
                    if (parts.length < 3) continue;
                    
                    String key = parts[0];
                    String value = parts.length > 1 ? parts[1] : "";
                    long timestamp = Long.parseLong(parts[2]);
                    boolean deleted = parts.length > 3 && Boolean.parseBoolean(parts[3]);
                    
                    KeyValue currentKv = deleted 
                        ? KeyValue.createTombstone(key, timestamp)
                        : new KeyValue(key, value, timestamp);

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

        // 删除旧的SSTable文件
        for (SSTable oldSSTable : oldSSTables) {
            File oldFile = oldSSTable.getFile();
            if (oldFile.exists() && oldFile.delete()) {
                logger.info("Deleted old SSTable: {}", oldFile.getName());
            } else {
                logger.warn("Failed to delete old SSTable: {}", oldFile.getName());
            }
        }

        logger.info("Compaction completed. New SSTable: {}", newSSTable.getFile().getName());
        return newSSTable;
    }
}
