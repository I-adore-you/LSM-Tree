package com.ego.lstt.lst;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BloomFilterTest {

    @Test
    void testAddAndMightContain() {
        BloomFilter filter = new BloomFilter(100, 0.01);
        
        filter.add("key1");
        filter.add("key2");
        filter.add("key3");
        
        assertTrue(filter.mightContain("key1"));
        assertTrue(filter.mightContain("key2"));
        assertTrue(filter.mightContain("key3"));
        assertFalse(filter.mightContain("key4")); // 不存在的key应该返回false
    }

    @Test
    void testFalsePositives() {
        // 布隆过滤器可能有误判，但不会漏判
        BloomFilter filter = new BloomFilter(10, 0.1); // 较高的误判率用于测试
        
        // 添加一些key
        for (int i = 0; i < 10; i++) {
            filter.add("key" + i);
        }
        
        // 验证已添加的key都能找到
        for (int i = 0; i < 10; i++) {
            assertTrue(filter.mightContain("key" + i), "Key " + i + " should be found");
        }
        
        // 不存在的key可能返回true（误判），但这是允许的
        // 重要的是，如果返回false，则一定不存在
    }

    @Test
    void testSerialization() {
        BloomFilter original = new BloomFilter(100, 0.01);
        original.add("key1");
        original.add("key2");
        
        byte[] bytes = original.toByteArray();
        BloomFilter restored = BloomFilter.fromByteArray(bytes, 100, 0.01);
        
        assertTrue(restored.mightContain("key1"));
        assertTrue(restored.mightContain("key2"));
    }
}

