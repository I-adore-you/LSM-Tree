package com.ego.lstt.es;

import java.util.List;
import java.io.IOException;

/**
 * LuceneSegmentDemo类 - 演示Lucene segment核心概念和持久化功能的示例程序
 * 用于学习Elasticsearch底层存储原理，包括事务日志和segment持久化
 */
public class LuceneSegmentDemo {
    
    public static void main(String[] args) {
        System.out.println("=== Elasticsearch Lucene Segment 学习示例（含持久化功能）===");
        
        // 数据目录
        String dataDir = "./data/demo_index_persistence";
        
        try {
            // 第一部分：演示写入和持久化
            System.out.println("\n=== 第一部分：索引创建与持久化演示 ===");
            
            // 1. 创建索引（带持久化功能）
            System.out.println("\n1. 创建支持持久化的索引...");
            Index index = new Index("demo_index", 5, dataDir, false); // 每个segment最多5个文档，便于演示多segment情况
            System.out.println("索引创建成功，数据目录: " + dataDir);
        
        // 2. 创建并添加文档（会自动记录到事务日志）
        System.out.println("\n2. 添加文档到索引（自动记录事务日志）...");
        
        // 文档1
        Document doc1 = new Document();
        doc1.addField("id", "1");
        doc1.addField("title", "Elasticsearch 入门指南");
        doc1.addField("content", "Elasticsearch 是一个分布式搜索引擎，基于Lucene构建。");
        doc1.addField("author", "张三");
        String docId1 = index.addDocument(doc1);
        System.out.println("添加文档1成功，文档ID: " + docId1 + "，已自动记录到事务日志");
        
        // 文档2
        Document doc2 = new Document();
        doc2.addField("id", "2");
        doc2.addField("title", "Lucene 核心原理");
        doc2.addField("content", "Lucene 是一个高性能的全文搜索引擎库，提供索引和搜索功能。");
        doc2.addField("author", "李四");
        String docId2 = index.addDocument(doc2);
        System.out.println("添加文档2成功，文档ID: " + docId2 + "，已自动记录到事务日志");
        
        // 文档3
        Document doc3 = new Document();
        doc3.addField("id", "3");
        doc3.addField("title", "Elasticsearch 高级特性");
        doc3.addField("content", "本教程介绍Elasticsearch的高级特性，包括聚合查询、分布式搜索等。");
        doc3.addField("author", "王五");
        String docId3 = index.addDocument(doc3);
        System.out.println("添加文档3成功，文档ID: " + docId3 + "，已自动记录到事务日志");
        
        // 3. 演示事务日志的保护作用（添加文档但不刷盘）
        System.out.println("\n3. 添加额外文档，但暂不刷盘（仅存在于内存和事务日志）...");
        Document doc4 = new Document();
        doc4.addField("id", "4");
        doc4.addField("title", "事务日志保护演示");
        doc4.addField("content", "此文档仅存在于内存和事务日志中，尚未持久化到磁盘。");
        doc4.addField("author", "系统管理员");
        String docId4 = index.addDocument(doc4);
        System.out.println("添加文档4成功，文档ID: " + docId4 + "，仅存在于内存和事务日志中");
        
        // 4. 搜索演示（从内存）
        System.out.println("\n4. 搜索演示（从内存）:");
        List<Document> results1 = index.search("title", "事务日志");
        System.out.println("找到 " + results1.size() + " 个匹配文档:");
        for (Document doc : results1) {
            System.out.println("  - " + doc.getField("title") + " (ID: " + doc.getField("id") + ")");
        }
        
        // 5. 演示刷盘操作
        System.out.println("\n5. 执行刷盘操作，将内存中的segment持久化到磁盘...");
        boolean flushResult = index.flushActiveSegment();
        System.out.println("刷盘操作 " + (flushResult ? "成功" : "失败") + ": 将segment写入磁盘，同时清空事务日志");
        
        // 6. 添加更多文档（测试新的事务日志记录）
        System.out.println("\n6. 添加更多文档（测试新的事务日志记录）...");
        Document doc5 = new Document();
        doc5.addField("id", "5");
        doc5.addField("title", "分布式系统设计");
        doc5.addField("content", "分布式系统设计的核心概念，包括一致性、可用性、分区容错等。");
        doc5.addField("author", "李四");
        String docId5 = index.addDocument(doc5);
        System.out.println("添加文档5成功，文档ID: " + docId5 + "，已记录到新的事务日志");
        
        // 7. 关闭索引（确保所有数据持久化）
        System.out.println("\n7. 关闭索引，确保所有数据持久化...");
        index.close();
        System.out.println("索引已成功关闭，所有数据已持久化");
        
        // 第二部分：演示从磁盘加载和恢复
        System.out.println("\n\n=== 第二部分：索引恢复与持久化演示 ===");
        
        // 8. 从磁盘重新加载索引
        System.out.println("\n8. 从磁盘重新加载索引（模拟重启）...");
        Index loadedIndex = new Index("demo_index", 5, dataDir, true);
        System.out.println("索引重新加载成功");
        
        // 9. 验证文档是否正确加载
        System.out.println("\n9. 验证文档是否正确加载:");
        System.out.println("索引名称: " + loadedIndex.getName());
        System.out.println("文档总数: " + loadedIndex.getDocCount());
        System.out.println("Segment数量: " + loadedIndex.getSegmentCount());
        
        // 10. 搜索测试（从持久化索引）
        System.out.println("\n10. 搜索测试（从持久化索引）:");
        
        // 搜索已持久化的文档
        System.out.println("\n10.1 搜索 '事务日志' 在 title 字段中:");
        List<Document> results2 = loadedIndex.search("title", "事务日志");
        System.out.println("找到 " + results2.size() + " 个匹配文档:");
        for (Document doc : results2) {
            System.out.println("  - " + doc.getField("title") + " (ID: " + doc.getField("id") + ")");
        }
        
        // 搜索 'elasticsearch' 相关文档
        System.out.println("\n10.2 搜索 'elasticsearch' 在 title 字段中:");
        List<Document> results3 = loadedIndex.search("title", "elasticsearch");
        System.out.println("找到 " + results3.size() + " 个匹配文档:");
        for (Document doc : results3) {
            System.out.println("  - " + doc.getField("title") + " (作者: " + doc.getField("author") + ")");
        }
        
        // 11. 添加新文档到已加载的索引
        System.out.println("\n11. 添加新文档到已加载的索引...");
        Document doc6 = new Document();
        doc6.addField("id", "6");
        doc6.addField("title", "Elasticsearch 性能优化");
        doc6.addField("content", "如何优化Elasticsearch的性能，包括索引优化、查询优化等技巧。");
        doc6.addField("author", "王五");
        String docId6 = loadedIndex.addDocument(doc6);
        System.out.println("添加文档6成功，文档ID: " + docId6);
        
        // 12. 根据文档ID获取文档
        System.out.println("\n12. 根据文档ID获取文档:");
        Document retrievedDoc = loadedIndex.getDocument(docId6);
        if (retrievedDoc != null) {
            System.out.println("检索到文档ID " + docId6 + " 的内容:");
            System.out.println("  ID: " + retrievedDoc.getField("id"));
            System.out.println("  标题: " + retrievedDoc.getField("title"));
            System.out.println("  作者: " + retrievedDoc.getField("author"));
        }
        
        // 13. 最终刷盘并关闭
        System.out.println("\n13. 最终刷盘并关闭索引...");
        loadedIndex.close();
        System.out.println("索引已成功关闭，所有数据已持久化");
        
        // 14. 总结持久化原理
        System.out.println("\n14. Elasticsearch持久化原理总结:");
        System.out.println("- Elasticsearch使用Lucene作为底层搜索引擎，实现了多层持久化机制");
        System.out.println("- 事务日志(Translog): 确保数据写入的持久性，防止系统崩溃导致数据丢失");
        System.out.println("- Segment持久化: 将内存中的索引数据写入磁盘文件，提供长期存储");
        System.out.println("- 重启恢复流程: 先从事务日志恢复未刷盘的数据，再加载磁盘中的segment");
        System.out.println("- 这种设计在保证数据安全的同时，提供了高性能的写入能力");
        
        System.out.println("\n=== 示例程序结束 ===");
        
        } catch (Exception e) {
            System.err.println("示例程序执行出错: " + e.getMessage());
            e.printStackTrace();
        }
    }
}