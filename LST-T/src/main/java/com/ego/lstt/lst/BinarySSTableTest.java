package com.ego.lstt.lst;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;

/**
 * 二进制SSTable测试类
 */
public class BinarySSTableTest {
    
    public static void main(String[] args) {
        try {
            // 1. 创建测试数据
            Map<String, KeyValue> testData = createTestData();
            
            // 2. 创建二进制SSTable
            String baseFilename = "test_binary_sstable";
            BinarySSTable binarySSTable = BinarySSTable.flushFromMemTableSnapshot(testData, baseFilename);
            
            System.out.println("二进制SSTable创建成功: " + binarySSTable.getFile().getAbsolutePath());
            System.out.println("文件大小: " + binarySSTable.getFile().length() + " bytes");
            
            // 3. 测试查找功能
            testLookup(binarySSTable, testData);
            
            // 4. 测试不存在的key
            testNonExistentKey(binarySSTable);
            
            // 5. 测试重新加载功能
            testReload(binarySSTable.getFile(), testData);
            
        } catch (Exception e) {
            e.printStackTrace();
        }
    }
    
    private static Map<String, KeyValue> createTestData() {
        Map<String, KeyValue> data = new HashMap<>();
        
        // 添加测试数据
        for (int i = 0; i < 100; i++) {
            String key = "key" + String.format("%03d", i);
            String value = "value" + i;
            data.put(key, new KeyValue(key, value, System.currentTimeMillis(), false));
        }
        
        // 添加一些删除标记
        data.put("key050", new KeyValue("key050", null, System.currentTimeMillis(), true));
        
        return data;
    }
    
    private static void testLookup(BinarySSTable sstable, Map<String, KeyValue> originalData) throws IOException {
        System.out.println("\n=== 测试查找功能 ===");
        
        // 测试几个关键key
        String[] testKeys = {"key001", "key050", "key099", "key025"};
        
        for (String key : testKeys) {
            String result = sstable.get(key);
            KeyValue original = originalData.get(key);
            
            if (original != null && original.isDeleted()) {
                System.out.println("Key: " + key + " - 预期: null (已删除), 实际: " + result);
                if (result == null) {
                    System.out.println("✓ 删除标记测试通过");
                } else {
                    System.out.println("✗ 删除标记测试失败");
                }
            } else {
                String expected = original != null ? original.getValue() : null;
                System.out.println("Key: " + key + " - 预期: " + expected + ", 实际: " + result);
                if ((expected == null && result == null) || 
                    (expected != null && expected.equals(result))) {
                    System.out.println("✓ 查找测试通过");
                } else {
                    System.out.println("✗ 查找测试失败");
                }
            }
        }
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
    
    private static void testReload(File sstableFile, Map<String, KeyValue> originalData) throws IOException {
        System.out.println("\n=== 测试重新加载功能 ===");
        
        // 从文件重新创建SSTable对象
        BinarySSTable reloadedSSTable = new BinarySSTable(sstableFile);
        
        // 测试查找功能
        String testKey = "key075";
        String result = reloadedSSTable.get(testKey);
        String expected = originalData.get(testKey).getValue();
        
        System.out.println("重新加载后查找 Key: " + testKey + " - 预期: " + expected + ", 实际: " + result);
        if (expected.equals(result)) {
            System.out.println("✓ 重新加载测试通过");
        } else {
            System.out.println("✗ 重新加载测试失败");
        }
    }
}