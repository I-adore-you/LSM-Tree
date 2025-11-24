package com.ego.lstt.es;

import java.io.*;
import java.util.*;
import java.util.logging.Logger;

/**
 * Segment类 - 索引段管理
 * 表示一个索引段，包含多个文档和对应的倒排索引，集成了Translog和持久化功能
 * 这是Lucene中Segment概念的简化实现，添加了Elasticsearch中的translog机制
 */
public class Segment {
    private static final Logger logger = Logger.getLogger(Segment.class.getName());
    
    // 段名称
    private final String name;
    
    // 文档ID到文档的映射
    private final Map<String, Document> documents;
    
    // 字段名到词项到PostingList的映射（倒排索引）
    // field -> term -> posting list
    private final Map<String, Map<String, PostingList>> invertedIndex;
    
    // 段中包含的文档数量
    private int docCount;
    
    // 删除标记集合
    private final Set<String> deletedDocs;
    
    // 事务日志引用
    private Translog translog;
    
    // 是否已刷新到磁盘
    private boolean flushed;
    
    // 段大小估计（字节）
    private int estimatedSizeBytes;
    
    public Segment(String name) {
        this.name = name;
        this.documents = new HashMap<>();
        this.invertedIndex = new HashMap<>();
        this.deletedDocs = new HashSet<>();
        this.docCount = 0;
        this.estimatedSizeBytes = 0;
        this.flushed = false;
    }
    
    /**
     * 设置事务日志
     * @param translog 事务日志对象
     */
    public void setTranslog(Translog translog) {
        this.translog = translog;
    }
    
    /**
     * 获取事务日志
     * @return 事务日志对象
     */
    public Translog getTranslog() {
        return translog;
    }
    
    /**
     * 添加文档到段中
     * @param docId 文档ID
     * @param document 要添加的文档
     */
    public void addDocument(String docId, Document document) {
        documents.put(docId, document);
        docCount++;
        
        // 更新估计大小
        estimatedSizeBytes += estimateDocumentSize(document);
        
        // 为文档中的每个字段创建倒排索引
        for (String fieldName : document.getFieldNames()) {
            String fieldValue = document.getField(fieldName);
            if (fieldValue != null && !fieldValue.isEmpty()) {
                // 简单分词：按空格分割
                String[] terms = fieldValue.toLowerCase().split("\\s+");
                
                // 为每个词项创建或更新倒排索引
                for (int position = 0; position < terms.length; position++) {
                    String term = terms[position].trim();
                    if (!term.isEmpty()) {
                        // 初始化字段的倒排索引结构
                        invertedIndex.computeIfAbsent(fieldName, k -> new HashMap<>());
                        
                        // 获取或创建词项的PostingList
                        PostingList postingList = invertedIndex.get(fieldName).computeIfAbsent(
                                term, PostingList::new);
                        
                        // 添加位置信息
                        postingList.addPosition(docId, position);
                    }
                }
            }
        }
    }
    
    /**
     * 估计文档大小（字节）
     */
    private int estimateDocumentSize(Document doc) {
        int size = 0;
        for (String fieldName : doc.getFieldNames()) {
            String fieldValue = doc.getField(fieldName);
            size += fieldName.length() + (fieldValue != null ? fieldValue.length() : 0);
        }
        return size;
    }
    
    /**
     * 通过文档ID获取文档
     * @param docId 文档ID
     * @return 文档对象，如果不存在或已删除返回null
     */
    public Document getDocument(String docId) {
        if (isDeleted(docId)) {
            return null;
        }
        return documents.get(docId);
    }
    
    /**
     * 删除文档
     * @param docId 文档ID
     * @return 是否成功删除
     */
    public boolean deleteDocument(String docId) {
        if (documents.containsKey(docId) && !deletedDocs.contains(docId)) {
            deletedDocs.add(docId);
            docCount--;
            return true;
        }
        return false;
    }
    
    /**
     * 检查文档是否已删除
     * @param docId 文档ID
     * @return 是否已删除
     */
    public boolean isDeleted(String docId) {
        return deletedDocs.contains(docId);
    }
    
    /**
     * 获取删除的文档ID集合
     */
    public Set<String> getDeletedDocs() {
        return new HashSet<>(deletedDocs);
    }
    
    /**
     * 在指定字段中搜索词项
     * @param fieldName 字段名
     * @param term 要搜索的词项
     * @return 包含该词项的文档ID集合（过滤掉已删除的文档）
     */
    public Set<String> search(String fieldName, String term) {
        Map<String, PostingList> fieldIndex = invertedIndex.get(fieldName);
        if (fieldIndex != null) {
            PostingList postingList = fieldIndex.get(term.toLowerCase());
            if (postingList != null) {
                // 过滤掉已删除的文档
                Set<String> results = new HashSet<>();
                for (String docId : postingList.getDocIds()) {
                    if (!isDeleted(docId)) {
                        results.add(docId);
                    }
                }
                return results;
            }
        }
        return Collections.emptySet();
    }
    
    /**
     * 获取指定字段和词项的PostingList
     * @param fieldName 字段名
     * @param term 词项
     * @return PostingList对象，如果不存在返回null
     */
    public PostingList getPostingList(String fieldName, String term) {
        Map<String, PostingList> fieldIndex = invertedIndex.get(fieldName);
        if (fieldIndex != null) {
            return fieldIndex.get(term.toLowerCase());
        }
        return null;
    }
    
    /**
     * 获取段大小估计
     */
    public int getEstimatedSizeBytes() {
        return estimatedSizeBytes;
    }
    
    /**
     * 获取段中包含的文档数量
     * @return 文档数量
     */
    public int getDocCount() {
        return docCount;
    }
    
    /**
     * 获取段名称
     * @return 段名称
     */
    public String getName() {
        return name;
    }
    
    /**
     * 获取段中所有的文档ID
     * @return 文档ID集合（过滤掉已删除的文档）
     */
    public Set<String> getAllDocIds() {
        Set<String> result = new HashSet<>();
        for (String docId : documents.keySet()) {
            if (!isDeleted(docId)) {
                result.add(docId);
            }
        }
        return result;
    }
    
    /**
     * 获取段中所有的文档ID（包括已删除的）
     */
    public Set<String> getAllDocIdsIncludingDeleted() {
        return new HashSet<>(documents.keySet());
    }
    
    /**
     * 获取段中包含的所有字段名
     * @return 字段名集合
     */
    public Set<String> getFieldNames() {
        return new HashSet<>(invertedIndex.keySet());
    }
    
    /**
     * 获取完整的倒排索引（用于持久化）
     * @return 倒排索引映射
     */
    public Map<String, Map<String, PostingList>> getInvertedIndex() {
        return invertedIndex;
    }
    
    /**
     * 获取文档映射（用于持久化）
     * @return 文档映射
     */
    public Map<String, Document> getDocuments() {
        return documents;
    }
    
    /**
     * 设置文档ID（用于从磁盘恢复）
     * @param docId 文档ID
     * @param document 文档对象
     */
    public void setDocument(String docId, Document document) {
        documents.put(docId, document);
        docCount++;
        estimatedSizeBytes += estimateDocumentSize(document);
    }
    
    /**
     * 设置删除标记（用于从磁盘恢复）
     */
    public void setDeleted(String docId) {
        if (documents.containsKey(docId)) {
            deletedDocs.add(docId);
            docCount--;
        }
    }
    
    /**
     * 刷新segment到磁盘
     * @param writer SegmentWriter对象
     * @return 是否成功刷新
     */
    public boolean flush(SegmentWriter writer) {
        try {
            // 写入segment到磁盘
            writer.writeSegment(this);
            flushed = true;
            
            // 清空事务日志
            if (translog != null) {
                translog.clear();
                logger.info("Cleared translog after successful flush");
            }
            
            logger.info("Segment flushed to disk: " + name);
            return true;
        } catch (Exception e) {
            logger.severe("Failed to flush segment to disk: " + e.getMessage());
            return false;
        }
    }
    
    /**
     * 检查segment是否已刷新到磁盘
     * @return 是否已刷新
     */
    public boolean isFlushed() {
        return flushed;
    }
    
    @Override
    public String toString() {
        return "Segment{" +
                "name='" + name + '\'' +
                ", docCount=" + docCount +
                ", fields=" + getFieldNames() +
                ", flushed=" + flushed +
                '}';
    }
}