package com.ego.lstt.lst;

import java.io.*;
import java.util.HashMap;
import java.util.Map;

public class SSTable {
    private final File file;
    // 稀疏索引：每隔sparseIndexInterval个key才建立索引
    // key -> 文件中的字节偏移量
    private Map<String, Long> sparseIndex;
    private BloomFilter bloomFilter;
    private static final int SPARSE_INDEX_INTERVAL = 10; // 每10个key建立一个索引

    public SSTable(File file) {
        this.file = file;
        this.sparseIndex = null; // 延迟加载索引
        this.bloomFilter = null; // 延迟加载布隆过滤器
    }

    // 将一个内存表的快照刷写到磁盘，形成SSTable文件
    public static SSTable flushFromMemTableSnapshot(Map<String, KeyValue> snapshot, String baseFilename) throws IOException {
        File sstFile = new File(baseFilename + "_" + System.currentTimeMillis() + ".sst");
        Map<String, Long> sparseIndex = new HashMap<>();
        
        // 创建布隆过滤器（预期元素数量为snapshot大小，误判率0.01）
        int expectedSize = snapshot.size();
        BloomFilter bloomFilter = new BloomFilter(Math.max(expectedSize, 100), 0.01);
        
        try (BufferedWriter writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(sstFile), "UTF-8"))) {
            long offset = 0;
            int count = 0;
            for (KeyValue kv : snapshot.values()) {
                // 稀疏索引：每隔SPARSE_INDEX_INTERVAL个key建立一个索引
                if (count % SPARSE_INDEX_INTERVAL == 0) {
                    sparseIndex.put(kv.getKey(), offset);
                }
                
                // 添加到布隆过滤器
                bloomFilter.add(kv.getKey());
                
                // 格式: key,value,timestamp,deleted
                String value = kv.getValue() != null ? kv.getValue() : "";
                String line = kv.getKey() + "," + value + "," + kv.getTimestamp() + "," + kv.isDeleted();
                writer.write(line);
                writer.newLine();
                
                // 更新偏移量（包括换行符）
                offset += line.getBytes("UTF-8").length + System.lineSeparator().getBytes("UTF-8").length;
                count++;
            }
        }
        
        SSTable ssTable = new SSTable(sstFile);
        ssTable.sparseIndex = sparseIndex; // 设置稀疏索引
        ssTable.bloomFilter = bloomFilter; // 设置布隆过滤器
        return ssTable;
    }

    // 从SSTable中查找一个键（使用布隆过滤器和稀疏索引优化）
    public String get(String key) throws IOException {
        // 延迟加载索引和布隆过滤器（如果文件是从磁盘加载的）
        if (sparseIndex == null) {
            loadIndexAndBloomFilter();
        }
        
        // 先使用布隆过滤器快速判断
        if (bloomFilter != null && !bloomFilter.mightContain(key)) {
            return null; // 布隆过滤器确定不存在
        }
        
        // 使用稀疏索引找到最近的索引点
        String startKey = findStartKey(key);
        if (startKey == null) {
            return null; // 没有找到合适的起始位置
        }
        
        // 从稀疏索引位置开始顺序扫描
        return scanFromPosition(startKey, key);
    }
    
    // 找到稀疏索引中最近的起始key（小于等于目标key的最大key）
    private String findStartKey(String targetKey) {
        String bestKey = null;
        for (String indexedKey : sparseIndex.keySet()) {
            if (indexedKey.compareTo(targetKey) <= 0) {
                if (bestKey == null || indexedKey.compareTo(bestKey) > 0) {
                    bestKey = indexedKey;
                }
            }
        }
        return bestKey;
    }
    
    // 从指定位置开始扫描查找key
    private String scanFromPosition(String startKey, String targetKey) throws IOException {
        Long startOffset = sparseIndex.get(startKey);
        if (startOffset == null) {
            return null;
        }
        
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            // 跳过到起始位置
            long currentOffset = 0;
            String line;
            boolean foundStart = false;
            
            while ((line = reader.readLine()) != null) {
                if (!foundStart) {
                    if (currentOffset == startOffset) {
                        foundStart = true;
                    } else {
                        currentOffset += line.getBytes("UTF-8").length + System.lineSeparator().getBytes("UTF-8").length;
                        continue;
                    }
                }
                
                // 从起始位置开始扫描
                String[] parts = line.split(",", 4);
                if (parts.length >= 4) {
                    String key = parts[0];
                    int compare = key.compareTo(targetKey);
                    if (compare == 0) {
                        // 找到目标key
                        boolean deleted = Boolean.parseBoolean(parts[3]);
                        if (deleted) {
                            return null; // 已删除
                        }
                        return parts[1]; // 返回value
                    } else if (compare > 0) {
                        // 已经超过目标key，说明不存在
                        return null;
                    }
                }
            }
        }
        return null;
    }

    // 加载索引和布隆过滤器（从文件读取时使用）
    private void loadIndexAndBloomFilter() throws IOException {
        sparseIndex = new HashMap<>();
        int count = 0;
        int totalKeys = 0;
        
        // 第一遍：统计key数量并建立稀疏索引
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            long offset = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split(",", 4);
                if (parts.length >= 4) {
                    totalKeys++;
                    // 稀疏索引：每隔SPARSE_INDEX_INTERVAL个key建立一个索引
                    if (count % SPARSE_INDEX_INTERVAL == 0) {
                        sparseIndex.put(parts[0], offset);
                    }
                    count++;
                }
                // 更新偏移量
                offset += line.getBytes("UTF-8").length + System.lineSeparator().getBytes("UTF-8").length;
            }
        }
        
        // 创建布隆过滤器
        bloomFilter = new BloomFilter(Math.max(totalKeys, 100), 0.01);
        
        // 第二遍：填充布隆过滤器
        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(file), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split(",", 4);
                if (parts.length >= 4) {
                    bloomFilter.add(parts[0]);
                }
            }
        }
    }

    public File getFile() {
        return file;
    }
}
