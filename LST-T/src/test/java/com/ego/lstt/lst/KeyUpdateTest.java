package com.ego.lstt.lst;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 测试Key更新和重复问题
 */
class KeyUpdateTest {
    @TempDir
    Path tempDir;

    @Test
    void testSameMemTableOverwrite() throws IOException {
        // 测试：同一MemTable中的覆盖
        SimpleLSMTree lsmTree = new SimpleLSMTree(1024 * 1024, tempDir.toFile().getAbsolutePath());
        
        // 快速连续操作（在同一个MemTable中）
        lsmTree.put("key1", "value1");
        lsmTree.put("key1", "value2");
        lsmTree.put("key1", "value3");
        
        // 应该返回最新的值
        assertEquals("value3", lsmTree.get("key1"));
        
        lsmTree.close();
    }

    @Test
    void testDifferentMemTableMultipleVersions() throws IOException {
        // 测试：不同MemTable中的多版本
        SimpleLSMTree lsmTree = new SimpleLSMTree(50 * 1024, tempDir.toFile().getAbsolutePath()); // 小阈值
        
        // 第一次写入
        lsmTree.put("key1", "value1");
        // 写入足够数据触发刷盘
        for (int i = 0; i < 100; i++) {
            lsmTree.put("key" + i, "value" + i + "_" + "x".repeat(50));
        }
        
        // 第二次写入（新的MemTable）
        lsmTree.put("key1", "value2");
        // 再次写入足够数据触发刷盘
        for (int i = 100; i < 200; i++) {
            lsmTree.put("key" + i, "value" + i + "_" + "x".repeat(50));
        }
        
        // 查询应该返回最新的值
        assertEquals("value2", lsmTree.get("key1"));
        
        lsmTree.close();
    }

    @Test
    void testPutThenDeleteSameMemTable() throws IOException {
        // 测试：同一MemTable中put后delete
        SimpleLSMTree lsmTree = new SimpleLSMTree(1024 * 1024, tempDir.toFile().getAbsolutePath());
        
        lsmTree.put("key1", "value1");
        lsmTree.delete("key1");
        
        // 应该返回null（已删除）
        assertNull(lsmTree.get("key1"));
        
        lsmTree.close();
    }

    @Test
    void testPutThenDeleteDifferentMemTable() throws IOException {
        // 测试：不同MemTable中put后delete
        SimpleLSMTree lsmTree = new SimpleLSMTree(50 * 1024, tempDir.toFile().getAbsolutePath());
        
        // 写入
        lsmTree.put("key1", "value1");
        // 触发刷盘
        for (int i = 0; i < 100; i++) {
            lsmTree.put("key" + i, "value" + i + "_" + "x".repeat(50));
        }
        
        // 删除（新的MemTable）
        lsmTree.delete("key1");
        // 再次触发刷盘
        for (int i = 100; i < 200; i++) {
            lsmTree.put("key" + i, "value" + i + "_" + "x".repeat(50));
        }
        
        // 查询应该返回null（已删除）
        assertNull(lsmTree.get("key1"));
        
        lsmTree.close();
    }

    @Test
    void testMultipleUpdatesAcrossSSTables() throws IOException {
        // 测试：跨多个SSTable的多次更新
        SimpleLSMTree lsmTree = new SimpleLSMTree(50 * 1024, tempDir.toFile().getAbsolutePath());
        
        // 多次更新同一个key，每次都会触发刷盘
        for (int i = 0; i < 5; i++) {
            lsmTree.put("key1", "value" + i);
            // 写入足够数据触发刷盘
            for (int j = 0; j < 100; j++) {
                lsmTree.put("filler_key_" + i + "_" + j, "filler_value_" + "x".repeat(50));
            }
        }
        
        // 查询应该返回最新的值
        assertEquals("value4", lsmTree.get("key1"));
        
        lsmTree.close();
    }
}

