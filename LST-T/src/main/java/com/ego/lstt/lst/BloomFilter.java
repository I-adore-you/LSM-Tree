package com.ego.lstt.lst;

import java.util.BitSet;

/**
 * 简单的布隆过滤器实现
 * 用于快速判断key是否可能存在于SSTable中，减少不必要的磁盘读取
 */
public class BloomFilter {
    private final BitSet bitSet;
    private final int bitSetSize;
    private final int numHashFunctions;

    public BloomFilter(int expectedElements, double falsePositiveRate) {
        // 计算所需的bit数组大小
        this.bitSetSize = (int) Math.ceil(-expectedElements * Math.log(falsePositiveRate) / (Math.log(2) * Math.log(2)));
        // 计算所需的哈希函数数量
        this.numHashFunctions = (int) Math.ceil((bitSetSize / (double) expectedElements) * Math.log(2));
        
        this.bitSet = new BitSet(bitSetSize);
    }

    /**
     * 添加元素到布隆过滤器
     */
    public void add(String key) {
        byte[] bytes = key.getBytes();
        for (int i = 0; i < numHashFunctions; i++) {
            int hash = hash(bytes, i);
            bitSet.set(Math.abs(hash % bitSetSize));
        }
    }

    /**
     * 检查key是否可能存在
     * @return true表示可能存在，false表示一定不存在
     */
    public boolean mightContain(String key) {
        byte[] bytes = key.getBytes();
        for (int i = 0; i < numHashFunctions; i++) {
            int hash = hash(bytes, i);
            if (!bitSet.get(Math.abs(hash % bitSetSize))) {
                return false; // 一定不存在
            }
        }
        return true; // 可能存在
    }

    /**
     * 简单的哈希函数（使用多个哈希函数模拟）
     */
    private int hash(byte[] bytes, int seed) {
        int hash = seed;
        for (byte b : bytes) {
            hash = hash * 31 + b;
        }
        return hash;
    }

    /**
     * 获取bit数组的字节表示（用于持久化）
     */
    public byte[] toByteArray() {
        return bitSet.toByteArray();
    }

    /**
     * 从字节数组恢复布隆过滤器
     */
    public static BloomFilter fromByteArray(byte[] bytes, int expectedElements, double falsePositiveRate) {
        BloomFilter filter = new BloomFilter(expectedElements, falsePositiveRate);
        filter.bitSet.clear();
        filter.bitSet.or(BitSet.valueOf(bytes));
        return filter;
    }

    public int getBitSetSize() {
        return bitSetSize;
    }

    public int getNumHashFunctions() {
        return numHashFunctions;
    }
}

