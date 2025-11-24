package com.ego.lstt.lst;

import java.io.IOException;

// 简单的日志工具类，用于替换SLF4J
class SimpleLogger {
    public static void info(String message) {
        System.out.println("[INFO] " + message);
    }
    
    public static void warn(String message) {
        System.out.println("[WARN] " + message);
    }
    
    public static void error(String message) {
        System.err.println("[ERROR] " + message);
    }
    
    public static void error(String message, Throwable e) {
        System.err.println("[ERROR] " + message);
        e.printStackTrace();
    }
}

/**
 * LSM-Tree 使用示例和测试类
 * 展示如何使用LSM-Tree的各种功能
 */
public class LSMTest {

    public static void main(String[] args) {
        System.out.println("=== LSM-Tree 测试开始 ===\n");

        // 测试1: 使用配置类创建LSM-Tree
        testWithConfig();

        // 测试2: 使用旧构造函数创建LSM-Tree
        testWithOldConstructor();

        // 测试3: 基本操作测试
        testBasicOperations();

        // 测试4: 大量数据测试（触发刷盘）
        testLargeData();

        // 测试5: 删除操作测试
        testDeleteOperations();

        // 测试6: 更新操作测试
        testUpdateOperations();

        // 测试7: 多实例管理器测试
        testMultiInstanceManager();

        System.out.println("\n=== LSM-Tree 测试完成 ===");
    }

    /**
     * 测试1: 使用配置类创建LSM-Tree
     */
    private static void testWithConfig() {
        System.out.println("【测试1】使用配置类创建LSM-Tree");
        try {
            LSMConfig config = new LSMConfig();
            SimpleLSMTree lsmTree = new SimpleLSMTree(config);
            
            System.out.println("✓ LSM-Tree创建成功");
            System.out.println("  - MemTable阈值: " + config.getMemTableThreshold() + " 字节");
            System.out.println("  - 数据目录: " + config.getDataDir());
            System.out.println("  - 压缩阈值: " + config.getCompactionThreshold());
            
            lsmTree.close();
        } catch (IOException e) {
            System.err.println("✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        }
        System.out.println();
    }

    /**
     * 测试2: 使用旧构造函数创建LSM-Tree（兼容性测试）
     */
    private static void testWithOldConstructor() {
        System.out.println("【测试2】使用旧构造函数创建LSM-Tree");
        try {
            SimpleLSMTree lsmTree = new SimpleLSMTree(10 * 1024 * 1024, "./test-data");
            System.out.println("✓ 使用旧构造函数创建成功");
            lsmTree.close();
        } catch (IOException e) {
            System.err.println("✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        }
        System.out.println();
    }

    /**
     * 测试3: 基本操作测试
     */
    private static void testBasicOperations() {
        System.out.println("【测试3】基本操作测试");
        SimpleLSMTree lsmTree = null;
        try {
            lsmTree = new SimpleLSMTree(1024 * 1024, "./test-data-basic");
            
            // 写入数据
            System.out.println("  写入数据...");
            lsmTree.put("key1", "value1");
            lsmTree.put("key2", "value2");
            lsmTree.put("key3", "value3");
            System.out.println("  ✓ 写入3条数据");
            
            // 读取数据
            System.out.println("  读取数据...");
            String value1 = lsmTree.get("key1");
            String value2 = lsmTree.get("key2");
            String value3 = lsmTree.get("key3");
            
            assert "value1".equals(value1);
            assert "value2".equals(value2);
            assert "value3".equals(value3);
            System.out.println("  ✓ 读取成功: key1=" + value1 + ", key2=" + value2 + ", key3=" + value3);
            
            // 读取不存在的key
            String notFound = lsmTree.get("not_exist");
            assert notFound == null;
            System.out.println("  ✓ 不存在的key正确返回null");
            
        } catch (IOException e) {
            System.err.println("  ✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (lsmTree != null) {
                try {
                    lsmTree.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
        System.out.println();
    }

    /**
     * 测试4: 大量数据测试（触发MemTable刷盘）
     */
    private static void testLargeData() {
        System.out.println("【测试4】大量数据测试（触发刷盘）");
        SimpleLSMTree lsmTree = null;
        try {
            // 使用较小的阈值以便快速触发刷盘
            lsmTree = new SimpleLSMTree(50 * 1024, "./test-data-large");
            
            System.out.println("  写入大量数据（每个值约100字节）...");
            int count = 100;
            for (int i = 0; i < count; i++) {
                String key = "large_key_" + i;
                String value = "large_value_" + i + "_" + "x".repeat(80);
                lsmTree.put(key, value);
            }
            System.out.println("  ✓ 写入" + count + "条数据");
            
            // 验证数据
            System.out.println("  验证数据...");
            String retrieved = lsmTree.get("large_key_50");
            assert retrieved != null && retrieved.contains("large_value_50");
            System.out.println("  ✓ 数据验证成功: " + retrieved.substring(0, Math.min(50, retrieved.length())) + "...");
            
        } catch (IOException e) {
            System.err.println("  ✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (lsmTree != null) {
                try {
                    lsmTree.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
        System.out.println();
    }

    /**
     * 测试5: 删除操作测试
     */
    private static void testDeleteOperations() {
        System.out.println("【测试5】删除操作测试");
        SimpleLSMTree lsmTree = null;
        try {
            lsmTree = new SimpleLSMTree(1024 * 1024, "./test-data-delete");
            
            // 写入数据
            lsmTree.put("delete_key1", "delete_value1");
            lsmTree.put("delete_key2", "delete_value2");
            System.out.println("  ✓ 写入2条数据");
            
            // 验证存在
            assert "delete_value1".equals(lsmTree.get("delete_key1"));
            System.out.println("  ✓ 数据存在验证成功");
            
            // 删除数据
            lsmTree.delete("delete_key1");
            System.out.println("  ✓ 删除delete_key1");
            
            // 验证删除
            String deleted = lsmTree.get("delete_key1");
            assert deleted == null;
            System.out.println("  ✓ 删除验证成功（返回null）");
            
            // 未删除的数据应该还在
            assert "delete_value2".equals(lsmTree.get("delete_key2"));
            System.out.println("  ✓ 其他数据未受影响");
            
        } catch (IOException e) {
            System.err.println("  ✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (lsmTree != null) {
                try {
                    lsmTree.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
        System.out.println();
    }

    /**
     * 测试6: 更新操作测试
     */
    private static void testUpdateOperations() {
        System.out.println("【测试6】更新操作测试");
        SimpleLSMTree lsmTree = null;
        try {
            lsmTree = new SimpleLSMTree(1024 * 1024, "./test-data-update");
            
            // 写入初始值
            lsmTree.put("update_key", "initial_value");
            String initial = lsmTree.get("update_key");
            assert "initial_value".equals(initial);
            System.out.println("  ✓ 初始值: " + initial);
            
            // 更新值
            lsmTree.put("update_key", "updated_value");
            String updated = lsmTree.get("update_key");
            assert "updated_value".equals(updated);
            System.out.println("  ✓ 更新后值: " + updated);
            
            // 再次更新
            lsmTree.put("update_key", "final_value");
            String finalValue = lsmTree.get("update_key");
            assert "final_value".equals(finalValue);
            System.out.println("  ✓ 最终值: " + finalValue);
            
        } catch (IOException e) {
            System.err.println("  ✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (lsmTree != null) {
                try {
                    lsmTree.close();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
        System.out.println();
    }

    /**
     * 测试7: 多实例管理器测试
     */
    private static void testMultiInstanceManager() {
        System.out.println("【测试7】多实例管理器测试");
        LSMTreeManager manager = null;
        try {
            // 创建管理器
            manager = new LSMTreeManager("./test-data-manager");
            System.out.println("  ✓ 创建LSMTreeManager成功");
            
            // 获取不同命名空间的实例
            SimpleLSMTree userData = manager.getInstance("user");
            SimpleLSMTree orderData = manager.getInstance("order");
            SimpleLSMTree productData = manager.getInstance("product");
            System.out.println("  ✓ 创建3个不同命名空间的实例");
            
            // 验证数据隔离
            userData.put("key1", "user_value1");
            orderData.put("key1", "order_value1");
            productData.put("key1", "product_value1");
            System.out.println("  ✓ 在不同实例中写入相同key的不同值");
            
            // 验证数据隔离
            assert "user_value1".equals(userData.get("key1"));
            assert "order_value1".equals(orderData.get("key1"));
            assert "product_value1".equals(productData.get("key1"));
            System.out.println("  ✓ 数据隔离验证成功");
            
            // 验证实例管理
            assert manager.hasInstance("user");
            assert manager.getInstanceCount() == 3;
            System.out.println("  ✓ 实例管理功能正常");
            
            // 验证获取已存在的实例
            SimpleLSMTree userData2 = manager.getInstance("user");
            assert userData == userData2; // 应该是同一个实例
            System.out.println("  ✓ 获取已存在实例返回同一对象");
            
        } catch (IOException e) {
            System.err.println("  ✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (manager != null) {
                try {
                    manager.closeAll();
                } catch (IOException e) {
                    e.printStackTrace();
                }
            }
        }
        System.out.println();
    }
}
