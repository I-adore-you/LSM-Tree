package com.ego.lstt.lst;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.HashMap;
import java.util.Map;
import java.util.TreeMap;

/**
 * 二进制格式SSTable实现
 * 采用更高效的文件组织格式，支持直接偏移量定位
 */
public class BinarySSTable {
    private final File file;
    private Map<String, Long> sparseIndex; // key -> 数据块偏移量
    private BloomFilter bloomFilter;
    private static final int SPARSE_INDEX_INTERVAL = 10;
    private static final int BLOCK_SIZE = 4096; // 4KB数据块
    
    // 文件格式常量
    private static final int MAGIC_NUMBER = 0x53535442; // "SSTB"
    private static final short VERSION = 1;
    
    // 文件结构偏移量
    private static final int HEADER_SIZE = 64; // 文件头部大小
    private static final int INDEX_OFFSET_POS = 16; // 索引块偏移量位置
    private static final int BLOOM_OFFSET_POS = 24; // 布隆过滤器偏移量位置
    private static final int DATA_SIZE_POS = 32; // 数据大小位置
    
    public BinarySSTable(File file) {
        this.file = file;
        this.sparseIndex = null;
        this.bloomFilter = null;
    }
    
    /**
     * 将内存表快照刷写到二进制格式SSTable文件
     */
    public static BinarySSTable flushFromMemTableSnapshot(Map<String, KeyValue> snapshot, String baseFilename) throws IOException {
        File sstFile = new File(baseFilename + "_" + System.currentTimeMillis() + ".bst");
        
        // 按key排序，确保数据有序
        TreeMap<String, KeyValue> sortedSnapshot = new TreeMap<>();
        for (KeyValue kv : snapshot.values()) {
            sortedSnapshot.put(kv.getKey(), kv);
        }
        
        Map<String, Long> sparseIndex = new HashMap<>();
        BloomFilter bloomFilter = new BloomFilter(Math.max(snapshot.size(), 100), 0.01);
        
        try (RandomAccessFile raf = new RandomAccessFile(sstFile, "rw");
             FileChannel channel = raf.getChannel()) {
            
            // 1. 写入文件头部
            writeFileHeader(channel, sortedSnapshot.size());
            
            // 2. 写入数据块并建立稀疏索引
            long dataOffset = HEADER_SIZE;
            int count = 0;
            
            for (Map.Entry<String, KeyValue> entry : sortedSnapshot.entrySet()) {
                String key = entry.getKey();
                KeyValue kv = entry.getValue();
                
                // 稀疏索引
                if (count % SPARSE_INDEX_INTERVAL == 0) {
                    sparseIndex.put(key, dataOffset);
                }
                
                // 添加到布隆过滤器
                bloomFilter.add(key);
                
                // 写入数据记录
                long recordSize = writeDataRecord(channel, dataOffset, key, kv);
                dataOffset += recordSize;
                count++;
            }
            
            // 3. 写入稀疏索引块
            long indexOffset = dataOffset;
            writeIndexBlock(channel, indexOffset, sparseIndex);
            
            // 4. 写入布隆过滤器
            long bloomOffset = indexOffset + getIndexBlockSize(sparseIndex);
            writeBloomFilter(channel, bloomOffset, bloomFilter);
            
            // 5. 更新文件头部中的索引位置信息
            updateHeaderPositions(channel, indexOffset, bloomOffset, dataOffset - HEADER_SIZE);
        }
        
        BinarySSTable binarySSTable = new BinarySSTable(sstFile);
        binarySSTable.sparseIndex = sparseIndex;
        binarySSTable.bloomFilter = bloomFilter;
        return binarySSTable;
    }
    
    /**
     * 写入文件头部
     */
    private static void writeFileHeader(FileChannel channel, int recordCount) throws IOException {
        ByteBuffer header = ByteBuffer.allocate(HEADER_SIZE);
        header.putInt(MAGIC_NUMBER); // 魔数
        header.putShort(VERSION);     // 版本号
        header.putInt(recordCount);   // 记录数量
        header.position(INDEX_OFFSET_POS);
        header.putLong(0); // 索引偏移量（稍后更新）
        header.putLong(0); // 布隆过滤器偏移量（稍后更新）
        header.putLong(0); // 数据大小（稍后更新）
        header.flip();
        channel.write(header, 0);
    }
    
    /**
     * 写入数据记录
     */
    private static long writeDataRecord(FileChannel channel, long offset, String key, KeyValue kv) throws IOException {
        String value = kv.getValue() != null ? kv.getValue() : "";
        
        // 计算记录大小
        int keyBytes = key.getBytes("UTF-8").length;
        int valueBytes = value.getBytes("UTF-8").length;
        int recordSize = 4 + keyBytes + 4 + valueBytes + 8 + 1; // 头部 + key + value + timestamp + deleted
        
        ByteBuffer buffer = ByteBuffer.allocate(recordSize);
        
        // 记录格式: [key长度(4字节)][key内容][value长度(4字节)][value内容][timestamp(8字节)][deleted(1字节)]
        buffer.putInt(keyBytes);
        buffer.put(key.getBytes("UTF-8"));
        buffer.putInt(valueBytes);
        buffer.put(value.getBytes("UTF-8"));
        buffer.putLong(kv.getTimestamp());
        buffer.put((byte) (kv.isDeleted() ? 1 : 0));
        
        buffer.flip();
        channel.write(buffer, offset);
        
        return recordSize;
    }
    
    /**
     * 写入索引块
     */
    private static void writeIndexBlock(FileChannel channel, long offset, Map<String, Long> sparseIndex) throws IOException {
        int indexSize = getIndexBlockSize(sparseIndex);
        ByteBuffer buffer = ByteBuffer.allocate(indexSize);
        
        buffer.putInt(sparseIndex.size()); // 索引项数量
        
        for (Map.Entry<String, Long> entry : sparseIndex.entrySet()) {
            String key = entry.getKey();
            byte[] keyBytes = key.getBytes("UTF-8");
            
            buffer.putInt(keyBytes.length); // key长度
            buffer.put(keyBytes);           // key内容
            buffer.putLong(entry.getValue()); // 偏移量
        }
        
        buffer.flip();
        channel.write(buffer, offset);
    }
    
    /**
     * 写入布隆过滤器
     */
    private static void writeBloomFilter(FileChannel channel, long offset, BloomFilter bloomFilter) throws IOException {
        byte[] bloomData = bloomFilter.toByteArray();
        ByteBuffer buffer = ByteBuffer.allocate(16 + bloomData.length);
        
        buffer.putInt(bloomData.length); // 布隆过滤器数据长度
        buffer.putInt(bloomFilter.getBitSetSize()); // bit数组大小
        buffer.putInt(bloomFilter.getNumHashFunctions()); // 哈希函数数量
        buffer.put(bloomData);            // 布隆过滤器数据
        
        buffer.flip();
        channel.write(buffer, offset);
    }
    
    /**
     * 更新文件头部中的位置信息
     */
    private static void updateHeaderPositions(FileChannel channel, long indexOffset, long bloomOffset, long dataSize) throws IOException {
        ByteBuffer buffer = ByteBuffer.allocate(24);
        buffer.putLong(indexOffset);
        buffer.putLong(bloomOffset);
        buffer.putLong(dataSize);
        buffer.flip();
        
        channel.write(buffer, INDEX_OFFSET_POS);
    }
    
    /**
     * 计算索引块大小
     */
    private static int getIndexBlockSize(Map<String, Long> sparseIndex) {
        int size = 4; // 索引项数量
        for (String key : sparseIndex.keySet()) {
            try {
                size += 4 + key.getBytes("UTF-8").length + 8; // key长度 + key内容 + 偏移量
            } catch (java.io.UnsupportedEncodingException e) {
                size += 4 + key.getBytes().length + 8; // 使用默认编码
            }
        }
        return size;
    }
    
    /**
     * 从二进制SSTable中查找键
     */
    public String get(String key) throws IOException {
        // 延迟加载索引和布隆过滤器
        if (sparseIndex == null) {
            loadIndexAndBloomFilter();
        }
        
        // 布隆过滤器检查
        if (bloomFilter != null && !bloomFilter.mightContain(key)) {
            return null;
        }
        
        // 使用稀疏索引找到起始位置
        String startKey = findStartKey(key);
        if (startKey == null) {
            return null;
        }
        
        // 直接定位到数据块进行扫描
        return scanFromPosition(startKey, key);
    }
    
    /**
     * 找到稀疏索引中最近的起始key
     */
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
    
    /**
     * 从指定位置开始扫描查找key
     */
    private String scanFromPosition(String startKey, String targetKey) throws IOException {
        Long startOffset = sparseIndex.get(startKey);
        if (startOffset == null) {
            return null;
        }
        
        try (RandomAccessFile raf = new RandomAccessFile(file, "r");
             FileChannel channel = raf.getChannel()) {
            
            // 直接定位到起始位置
            long currentOffset = startOffset;
            
            // 获取数据部分的结束位置（数据部分从HEADER_SIZE开始）
            long dataEndOffset = HEADER_SIZE + getDataSize();
            
            while (currentOffset < dataEndOffset) {
                // 读取记录
                DataRecord record = readDataRecord(channel, currentOffset);
                if (record == null) {
                    break;
                }
                
                int compare = record.key.compareTo(targetKey);
                if (compare == 0) {
                    return record.deleted ? null : record.value;
                } else if (compare > 0) {
                    return null; // 已超过目标key
                }
                
                // 移动到下一条记录
                currentOffset += record.recordSize;
            }
        }
        
        return null;
    }
    
    /**
     * 读取数据记录
     */
    private DataRecord readDataRecord(FileChannel channel, long offset) throws IOException {
        // 读取记录头部（key长度）
        ByteBuffer keyLenBuffer = ByteBuffer.allocate(4);
        channel.read(keyLenBuffer, offset);
        keyLenBuffer.flip();
        int keyLen = keyLenBuffer.getInt();
        
        if (keyLen <= 0 || keyLen > 1024 * 1024) { // 安全检查
            return null;
        }
        
        // 读取key
        ByteBuffer keyBuffer = ByteBuffer.allocate(keyLen);
        channel.read(keyBuffer, offset + 4);
        keyBuffer.flip();
        String key = new String(keyBuffer.array(), java.nio.charset.StandardCharsets.UTF_8);
        
        // 读取value长度
        ByteBuffer valueLenBuffer = ByteBuffer.allocate(4);
        channel.read(valueLenBuffer, offset + 4 + keyLen);
        valueLenBuffer.flip();
        int valueLen = valueLenBuffer.getInt();
        
        // 读取value
        ByteBuffer valueBuffer = ByteBuffer.allocate(valueLen);
        channel.read(valueBuffer, offset + 8 + keyLen);
        valueBuffer.flip();
        String value = new String(valueBuffer.array(), java.nio.charset.StandardCharsets.UTF_8);
        
        // 读取timestamp
        ByteBuffer timestampBuffer = ByteBuffer.allocate(8);
        channel.read(timestampBuffer, offset + 8 + keyLen + valueLen);
        timestampBuffer.flip();
        long timestamp = timestampBuffer.getLong();
        
        // 读取deleted标志
        ByteBuffer deletedBuffer = ByteBuffer.allocate(1);
        channel.read(deletedBuffer, offset + 16 + keyLen + valueLen);
        deletedBuffer.flip();
        boolean deleted = deletedBuffer.get() == 1;
        
        int recordSize = 4 + keyLen + 4 + valueLen + 8 + 1;
        
        return new DataRecord(key, value, timestamp, deleted, recordSize);
    }
    
    /**
     * 加载索引和布隆过滤器
     */
    private void loadIndexAndBloomFilter() throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r");
             FileChannel channel = raf.getChannel()) {
            
            // 读取文件头部
            ByteBuffer header = ByteBuffer.allocate(HEADER_SIZE);
            channel.read(header, 0);
            header.flip();
            
            // 验证魔数
            int magic = header.getInt();
            if (magic != MAGIC_NUMBER) {
                throw new IOException("Invalid binary SSTable file format");
            }
            
            // 读取索引和布隆过滤器位置
            header.position(INDEX_OFFSET_POS);
            long indexOffset = header.getLong();
            long bloomOffset = header.getLong();
            
            // 加载稀疏索引
            sparseIndex = readIndexBlock(channel, indexOffset);
            
            // 加载布隆过滤器
            bloomFilter = readBloomFilter(channel, bloomOffset);
        }
    }
    
    /**
     * 读取索引块
     */
    private Map<String, Long> readIndexBlock(FileChannel channel, long offset) throws IOException {
        Map<String, Long> index = new HashMap<>();
        
        // 读取索引项数量
        ByteBuffer countBuffer = ByteBuffer.allocate(4);
        channel.read(countBuffer, offset);
        countBuffer.flip();
        int count = countBuffer.getInt();
        
        long currentOffset = offset + 4;
        for (int i = 0; i < count; i++) {
            // 读取key长度
            ByteBuffer keyLenBuffer = ByteBuffer.allocate(4);
            channel.read(keyLenBuffer, currentOffset);
            keyLenBuffer.flip();
            int keyLen = keyLenBuffer.getInt();
            
            // 读取key
            ByteBuffer keyBuffer = ByteBuffer.allocate(keyLen);
            channel.read(keyBuffer, currentOffset + 4);
            keyBuffer.flip();
            String key = new String(keyBuffer.array(), java.nio.charset.StandardCharsets.UTF_8);
            
            // 读取偏移量
            ByteBuffer offsetBuffer = ByteBuffer.allocate(8);
            channel.read(offsetBuffer, currentOffset + 4 + keyLen);
            offsetBuffer.flip();
            long dataOffset = offsetBuffer.getLong();
            
            index.put(key, dataOffset);
            currentOffset += 4 + keyLen + 8;
        }
        
        return index;
    }
    
    /**
     * 读取布隆过滤器
     */
    private BloomFilter readBloomFilter(FileChannel channel, long offset) throws IOException {
        // 读取布隆过滤器数据长度
        ByteBuffer lenBuffer = ByteBuffer.allocate(4);
        channel.read(lenBuffer, offset);
        lenBuffer.flip();
        int bloomLen = lenBuffer.getInt();
        
        // 读取布隆过滤器参数
        ByteBuffer paramBuffer = ByteBuffer.allocate(8);
        channel.read(paramBuffer, offset + 4);
        paramBuffer.flip();
        int bitSetSize = paramBuffer.getInt();
        int numHashFunctions = paramBuffer.getInt();
        
        // 读取布隆过滤器数据
        ByteBuffer bloomBuffer = ByteBuffer.allocate(bloomLen);
        channel.read(bloomBuffer, offset + 12);
        bloomBuffer.flip();
        
        // 使用反射重建布隆过滤器，避免参数不一致问题
        BloomFilter filter = new BloomFilter(100, 0.01); // 使用默认参数创建
        
        try {
            // 使用反射设置bitSet
            java.lang.reflect.Field bitSetField = BloomFilter.class.getDeclaredField("bitSet");
            java.lang.reflect.Field bitSetSizeField = BloomFilter.class.getDeclaredField("bitSetSize");
            java.lang.reflect.Field numHashFunctionsField = BloomFilter.class.getDeclaredField("numHashFunctions");
            
            bitSetField.setAccessible(true);
            bitSetSizeField.setAccessible(true);
            numHashFunctionsField.setAccessible(true);
            
            // 设置bitSet
            java.util.BitSet restoredBitSet = java.util.BitSet.valueOf(bloomBuffer.array());
            bitSetField.set(filter, restoredBitSet);
            
            // 设置参数
            bitSetSizeField.set(filter, bitSetSize);
            numHashFunctionsField.set(filter, numHashFunctions);
        } catch (Exception e) {
            System.err.println("警告：无法设置布隆过滤器参数，使用默认参数: " + e.getMessage());
        }
        
        return filter;
    }
    
    /**
     * 获取数据部分大小
     */
    private long getDataSize() throws IOException {
        try (RandomAccessFile raf = new RandomAccessFile(file, "r")) {
            ByteBuffer buffer = ByteBuffer.allocate(8);
            raf.getChannel().read(buffer, DATA_SIZE_POS);
            buffer.flip();
            return buffer.getLong();
        }
    }
    
    public File getFile() {
        return file;
    }
    
    /**
     * 数据记录内部类
     */
    private static class DataRecord {
        final String key;
        final String value;
        final long timestamp;
        final boolean deleted;
        final int recordSize;
        
        DataRecord(String key, String value, long timestamp, boolean deleted, int recordSize) {
            this.key = key;
            this.value = value;
            this.timestamp = timestamp;
            this.deleted = deleted;
            this.recordSize = recordSize;
        }
    }
}