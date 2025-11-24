package com.ego.lstt.lst;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * 二进制SSTable调试测试类
 */
public class BinarySSTableDebugTest {
    
    public static void main(String[] args) {
        try {
            // 1. 创建少量测试数据便于调试
            Map<String, KeyValue> testData = createSmallTestData();
            
            // 2. 创建二进制SSTable
            String baseFilename = "debug_binary_sstable";
            BinarySSTable binarySSTable = BinarySSTable.flushFromMemTableSnapshot(testData, baseFilename);
            
            System.out.println("调试SSTable创建成功: " + binarySSTable.getFile().getAbsolutePath());
            System.out.println("文件大小: " + binarySSTable.getFile().length() + " bytes");
            
            // 3. 测试所有key
            testAllKeys(binarySSTable, testData);
            
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    
    private static Map<String, KeyValue> createSmallTestData() {
        Map<String, KeyValue> data = new HashMap<>();
        
        // 只创建少量数据便于调试
        for (int i = 0; i < 20; i++) {
            String key = "key" + String.format("%03d", i);
            String value = "value" + i;
            data.put(key, new KeyValue(key, value, System.currentTimeMillis(), false));
        }
        
        // 添加一个删除标记
        data.put("key010", new KeyValue("key010", null, System.currentTimeMillis(), true));
        
        System.out.println("测试数据: " + data.keySet());
        return data;
    }
    
    private static void testAllKeys(BinarySSTable sstable, Map<String, KeyValue> originalData) throws IOException {
        System.out.println("\n=== 测试所有key ===");
        
        int successCount = 0;
        int failCount = 0;
        
        for (String key : originalData.keySet()) {
            String result = sstable.get(key);
            KeyValue original = originalData.get(key);
            
            if (original != null && original.isDeleted()) {
                if (result == null) {
                    System.out.println("✓ " + key + " - 删除标记正确");
                    successCount++;
                } else {
                    System.out.println("✗ " + key + " - 删除标记错误，预期: null, 实际: " + result);
                    failCount++;
                }
            } else {
                String expected = original != null ? original.getValue() : null;
                if ((expected == null && result == null) || 
                    (expected != null && expected.equals(result))) {
                    System.out.println("✓ " + key + " - 查找正确");
                    successCount++;
                } else {
                    System.out.println("✗ " + key + " - 查找错误，预期: " + expected + ", 实际: " + result);
                    failCount++;
                }
            }
        }
        
        System.out.println("\n测试结果: 成功 " + successCount + " 个，失败 " + failCount + " 个");
        
        // 测试不存在的key
        testNonExistentKey(sstable);
    }
    
    private static void testNonExistentKey(BinarySSTable sstable) throws IOException {
        System.out.println("\n=== 测试不存在的key ===");
        
        String nonExistentKey = "key999";
        String result = sstable.get(nonExistentKey);
        
        System.out.println("Key: " + nonExistentKey + " - 预期: null, 实际: " + result);
        if (result == null) {
            System.out.println("✓ 不存在key测试通过");
        } else {
            System.out.println("✗ 不存在key测试失败");
        }
    }
}