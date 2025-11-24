package com.ego.lstt.lst;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class LSMTreeManagerTest {
    @TempDir
    Path tempDir;
    
    private LSMTreeManager manager;
    private String baseDataDir;

    @BeforeEach
    void setUp() {
        baseDataDir = tempDir.toFile().getAbsolutePath();
        LSMConfig config = new LSMConfig() {
            @Override
            public long getMemTableThreshold() {
                return 1024 * 1024; // 1MB for testing
            }
            
            @Override
            public String getDataDir() {
                return baseDataDir;
            }
            
            @Override
            public int getCompactionThreshold() {
                return 3;
            }
            
            @Override
            public int getSparseIndexInterval() {
                return 10;
            }
            
            @Override
            public double getBloomFilterFalsePositiveRate() {
                return 0.01;
            }
        };
        manager = new LSMTreeManager(config, baseDataDir);
    }

    @AfterEach
    void tearDown() throws IOException {
        if (manager != null) {
            manager.closeAll();
        }
    }

    @Test
    void testGetInstance() throws IOException {
        // 获取实例
        SimpleLSMTree instance1 = manager.getInstance("namespace1");
        assertNotNull(instance1);
        
        // 再次获取应该返回同一个实例
        SimpleLSMTree instance2 = manager.getInstance("namespace1");
        assertSame(instance1, instance2);
        
        // 不同命名空间返回不同实例
        SimpleLSMTree instance3 = manager.getInstance("namespace2");
        assertNotSame(instance1, instance3);
    }

    @Test
    void testMultipleInstances() throws IOException {
        // 创建多个实例
        SimpleLSMTree userData = manager.getInstance("user");
        SimpleLSMTree orderData = manager.getInstance("order");
        SimpleLSMTree productData = manager.getInstance("product");
        
        // 验证它们是不同的实例
        assertNotSame(userData, orderData);
        assertNotSame(userData, productData);
        assertNotSame(orderData, productData);
        
        // 验证数据隔离
        userData.put("key1", "user_value1");
        orderData.put("key1", "order_value1");
        productData.put("key1", "product_value1");
        
        assertEquals("user_value1", userData.get("key1"));
        assertEquals("order_value1", orderData.get("key1"));
        assertEquals("product_value1", productData.get("key1"));
    }

    @Test
    void testDataIsolation() throws IOException {
        SimpleLSMTree instance1 = manager.getInstance("ns1");
        SimpleLSMTree instance2 = manager.getInstance("ns2");
        
        // 在instance1中写入数据
        instance1.put("key1", "value1");
        instance1.put("key2", "value2");
        
        // instance2中不应该有这些数据
        assertNull(instance2.get("key1"));
        assertNull(instance2.get("key2"));
        
        // 在instance2中写入数据
        instance2.put("key1", "value1_ns2");
        instance2.put("key3", "value3");
        
        // instance1中不应该有instance2的数据
        assertEquals("value1", instance1.get("key1")); // 不同的值
        assertNull(instance1.get("key3"));
    }

    @Test
    void testHasInstance() {
        assertFalse(manager.hasInstance("test"));
        
        manager.getInstance("test");
        assertTrue(manager.hasInstance("test"));
    }

    @Test
    void testGetAllNamespaces() {
        manager.getInstance("ns1");
        manager.getInstance("ns2");
        manager.getInstance("ns3");
        
        assertEquals(3, manager.getInstanceCount());
        assertTrue(manager.getAllNamespaces().contains("ns1"));
        assertTrue(manager.getAllNamespaces().contains("ns2"));
        assertTrue(manager.getAllNamespaces().contains("ns3"));
    }

    @Test
    void testRemoveInstance() throws IOException {
        SimpleLSMTree instance = manager.getInstance("test");
        instance.put("key1", "value1");
        
        assertTrue(manager.hasInstance("test"));
        
        manager.removeInstance("test");
        
        assertFalse(manager.hasInstance("test"));
    }

    @Test
    void testGetInstanceIfExists() {
        assertNull(manager.getInstanceIfExists("nonexistent"));
        
        SimpleLSMTree instance = manager.getInstance("test");
        assertSame(instance, manager.getInstanceIfExists("test"));
    }

    @Test
    void testCloseAll() throws IOException {
        SimpleLSMTree instance1 = manager.getInstance("ns1");
        SimpleLSMTree instance2 = manager.getInstance("ns2");
        
        instance1.put("key1", "value1");
        instance2.put("key1", "value1");
        
        manager.closeAll();
        
        assertEquals(0, manager.getInstanceCount());
    }
}

