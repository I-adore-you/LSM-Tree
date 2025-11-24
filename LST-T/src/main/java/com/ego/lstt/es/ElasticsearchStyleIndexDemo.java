package com.ego.lstt.es;

import java.io.IOException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * ES风格索引功能演示程序
 * 展示我们实现的高级特性：
 * - 段合并策略
 * - 完善的WAL设计（循环覆盖、校验和、安全同步）
 * - 删除标记和更新机制
 * - 自动刷新和flush策略
 */
public class ElasticsearchStyleIndexDemo {

    // 简单的日志工具类
    static class SimpleLogger {
        public static void info(String message) {
            System.out.println("[INFO] " + message);
        }
        
        public static void warn(String message) {
            System.out.println("[WARN] " + message);
        }
        
        public static void error(String message) {
            System.err.println("[ERROR] " + message);
        }
    }

    public static void main(String[] args) {
        System.out.println("=== ES风格索引功能演示开始 ===\n");

        // 测试1: 创建索引并配置
        testIndexCreation();

        // 测试2: 基本文档操作
        testBasicDocumentOperations();

        // 测试3: 删除和更新功能
        testDeleteAndUpdate();

        // 测试4: 自动刷新和flush策略
        testRefreshAndFlush();

        // 测试5: 段合并演示
        testSegmentMerge();

        // 测试6: WAL恢复演示
        testWALRecovery();

        System.out.println("\n=== ES风格索引功能演示完成 ===");
    }

    /**
     * 测试1: 创建索引并配置
     */
    private static void testIndexCreation() {
        System.out.println("【测试1】创建索引并配置");
        Index index = null;
        try {
            // 创建索引
            String indexName = "test_index";
            String dataDirectory = "./test-index-data";
            index = new Index(indexName, 1000, dataDirectory, false, 
                             5000, 30000, 1024*1024, 512*1024*1024, 3, 10000);
            System.out.println("✓ 索引创建成功");
            System.out.println("  - 索引名称: " + indexName);
            System.out.println("  - 数据目录: " + dataDirectory);
            System.out.println("  - 刷新间隔: 5000ms");
            System.out.println("  - Flush间隔: 30000ms");
            System.out.println("  - 段合并阈值: 3");
            
        } catch (Exception e) {
            SimpleLogger.error("✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (index != null) {
                try {
                    index.close();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
        System.out.println();
    }

    /**
     * 测试2: 基本文档操作
     */
    private static void testBasicDocumentOperations() {
        System.out.println("【测试2】基本文档操作");
        Index index = null;
        try {
            // 创建索引
            index = new Index("basic_doc_index", 1000, "./test-basic-doc-data", false, 5000, 30000, 1000000, 512*1024*1024, 5, 30000);
            
            // 创建文档
            Document doc1 = new Document();
            doc1.addField("title", "Elasticsearch Style Index");
            doc1.addField("content", "This is a demo of Elasticsearch style indexing");
            doc1.addField("author", "Demo User");
            doc1.addField("date", "2024-01-01");
            
            // 添加文档
            String docId1 = index.addDocument(doc1);
            System.out.println("✓ 文档添加成功，ID: " + docId1);
            
            // 查询文档
            Document retrieved = index.getDocument(docId1);
            System.out.println("✓ 文档查询成功:");
            System.out.println("  - Title: " + retrieved.getField("title"));
            System.out.println("  - Content: " + retrieved.getField("content"));
            
            // 搜索文档
            List<Document> results = index.search("content", "Elasticsearch");
            System.out.println("✓ 搜索结果数量: " + results.size());
            System.out.println("  - 匹配文档: " + results);
            
        } catch (Exception e) {
            SimpleLogger.error("✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (index != null) {
                try {
                    index.close();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
        System.out.println();
    }

    /**
     * 测试3: 删除和更新功能
     */
    private static void testDeleteAndUpdate() {
        System.out.println("【测试3】删除和更新功能");
        Index index = null;
        try {
            // 创建索引
            index = new Index("delete_update_index", 5000, "./test-delete-update-data", true);
            
            // 添加文档
            Document doc = new Document();
            doc.addField("name", "Test Document");
            doc.addField("status", "active");
            String docId = index.addDocument(doc);
            System.out.println("✓ 文档添加成功，ID: " + docId);
            
            // 验证文档存在
            Document retrieved = index.getDocument(docId);
            System.out.println("✓ 文档验证成功，Status: " + retrieved.getField("status"));
            
            // 更新文档
            Document updatedDoc = new Document();
            updatedDoc.addField("name", "Test Document");
            updatedDoc.addField("status", "updated");
            String newDocId = index.updateDocument(docId, updatedDoc);
            System.out.println("✓ 文档更新成功，新ID: " + newDocId);
            
            // 验证更新
            Document updatedRetrieved = index.getDocument(newDocId);
            System.out.println("✓ 更新验证成功，New Status: " + updatedRetrieved.getField("status"));
            
            // 验证旧ID不存在
            Document oldDoc = index.getDocument(docId);
            System.out.println("✓ 旧文档已标记为删除: " + (oldDoc == null));
            
            // 删除文档
            boolean deleted = index.deleteDocument(newDocId);
            System.out.println("✓ 文档删除成功: " + deleted);
            
            // 验证删除
            Document deletedDoc = index.getDocument(newDocId);
            System.out.println("✓ 删除验证成功: " + (deletedDoc == null));
            
        } catch (Exception e) {
            SimpleLogger.error("✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (index != null) {
                try {
                    index.close();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
        System.out.println();
    }

    /**
     * 测试4: 自动刷新和flush策略
     */
    private static void testRefreshAndFlush() {
        System.out.println("【测试4】自动刷新和flush策略");
        Index index = null;
        try {
            // 创建索引，设置较短的刷新间隔
            index = new Index("refresh_flush_index", 2000, "./test-refresh-flush-data", true);
            
            // 添加文档
            for (int i = 0; i < 5; i++) {
                Document doc = new Document();
                doc.addField("id", String.valueOf(i));
                doc.addField("content", "Refresh and flush test document " + i);
                index.addDocument(doc);
            }
            System.out.println("✓ 添加5个文档");
            
            // 等待自动刷新
            System.out.println("  等待自动刷新...");
            TimeUnit.SECONDS.sleep(3);
            
            // 搜索以验证刷新
            List<Document> results = index.search("content", "test");
            System.out.println("✓ 搜索到文档数量: " + results.size());
            
            // 手动触发flush
            System.out.println("  手动触发flush...");
            index.flushAll();
            System.out.println("✓ 手动flush完成");
            
        } catch (Exception e) {
            SimpleLogger.error("✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (index != null) {
                try {
                    index.close();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
        System.out.println();
    }

    /**
     * 测试5: 段合并演示
     */
    private static void testSegmentMerge() {
        System.out.println("【测试5】段合并演示");
        Index index = null;
        try {
            // 创建索引，设置较低的合并阈值
            index = new Index("merge_index", 5000, "./test-merge-data", true); // 小的flushSizeBytes以便快速创建多个段
            
            System.out.println("  添加文档以创建多个段...");
            for (int i = 0; i < 10; i++) {
                Document doc = new Document();
                doc.addField("id", String.valueOf(i));
                doc.addField("content", "Merge test document " + i + " " + "x".repeat(500)); // 较大的文档以触发flush
                index.addDocument(doc);
                // 每次添加后手动flush以创建多个段
                index.flushActiveSegment();
            }
            
            // 显示当前段数量
            int initialSegmentCount = index.getSegmentCount();
            System.out.println("✓ 初始段数量: " + initialSegmentCount);
            
            // 手动触发合并
            System.out.println("  手动触发段合并...");
            index.forceMergeAll();
            
            // 显示合并后的段数量
            int finalSegmentCount = index.getSegmentCount();
            System.out.println("✓ 合并后段数量: " + finalSegmentCount);
            System.out.println("✓ 合并效果: 减少了 " + (initialSegmentCount - finalSegmentCount) + " 个段");
            
        } catch (Exception e) {
            SimpleLogger.error("✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (index != null) {
                try {
                    index.close();
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
        System.out.println();
    }

    /**
     * 测试6: WAL恢复演示
     */
    private static void testWALRecovery() {
        System.out.println("【测试6】WAL恢复演示");
        Index index1 = null;
        Index index2 = null;
        
        try {
            // 1. 创建索引并添加数据
            index1 = new Index("wal_recovery_index", 5000, "./test-wal-recovery-data", true);
            
            System.out.println("  阶段1: 添加测试数据...");
            Map<String, String> testData = new HashMap<>();
            testData.put("doc1", "WAL recovery test document 1");
            testData.put("doc2", "WAL recovery test document 2");
            testData.put("doc3", "WAL recovery test document 3");
            
            Map<String, String> docIds = new HashMap<>();
            
            for (Map.Entry<String, String> entry : testData.entrySet()) {
                Document doc = new Document();
                doc.addField("id", entry.getKey());
                doc.addField("content", entry.getValue());
                String docId = index1.addDocument(doc);
                docIds.put(entry.getKey(), docId);
                System.out.println("  ✓ 添加文档: " + entry.getKey() + " -> " + docId);
            }
            
            // 更新一个文档
            String updateDocId = docIds.get("doc2");
            Document updatedDoc = new Document();
            updatedDoc.addField("id", "doc2");
            updatedDoc.addField("content", "Updated WAL recovery test document 2");
            String newDocId = index1.updateDocument(updateDocId, updatedDoc);
            docIds.put("doc2", newDocId);
            System.out.println("  ✓ 更新文档: doc2 -> " + newDocId);
            
            // 删除一个文档
            String deleteDocId = docIds.get("doc3");
            index1.deleteDocument(deleteDocId);
            System.out.println("  ✓ 删除文档: doc3 -> " + deleteDocId);
            
            // 关闭索引
            index1.close();
            System.out.println("  ✓ 关闭索引");
            
            // 2. 重新打开索引，测试WAL恢复
            System.out.println("  阶段2: 重新打开索引并验证WAL恢复...");
            index2 = new Index("wal_recovery_index", 5000, "./test-wal-recovery-data", true);
            
            // 验证数据恢复
            Document doc1 = index2.getDocument(docIds.get("doc1"));
            Document doc2 = index2.getDocument(docIds.get("doc2"));
            Document doc3 = index2.getDocument(deleteDocId);
            
            System.out.println("✓ 文档1恢复验证: " + (doc1 != null && "WAL recovery test document 1".equals(doc1.getField("content"))));
            System.out.println("✓ 文档2更新恢复验证: " + (doc2 != null && "Updated WAL recovery test document 2".equals(doc2.getField("content"))));
            System.out.println("✓ 文档3删除恢复验证: " + (doc3 == null));
            
        } catch (Exception e) {
            SimpleLogger.error("✗ 测试失败: " + e.getMessage());
            e.printStackTrace();
        } finally {
            if (index1 != null) {
                try { index1.close(); } catch (Exception e) {}
            }
            if (index2 != null) {
                try { index2.close(); } catch (Exception e) {}
            }
        }
        System.out.println();
    }
}