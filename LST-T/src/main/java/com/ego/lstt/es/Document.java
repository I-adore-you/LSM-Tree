package com.ego.lstt.es;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Document类 - 表示一个文档，包含多个字段（field）
 * 这是Lucene中文档概念的简化实现，用于学习Elasticsearch底层存储原理
 */
public class Document {
    // 使用Map存储字段名和字段值
    private final Map<String, String> fields;
    
    public Document() {
        this.fields = new HashMap<>();
    }
    
    /**
     * 添加字段到文档
     * @param fieldName 字段名
     * @param fieldValue 字段值
     */
    public void addField(String fieldName, String fieldValue) {
        fields.put(fieldName, fieldValue);
    }
    
    /**
     * 获取字段值
     * @param fieldName 字段名
     * @return 字段值，如果不存在返回null
     */
    public String getField(String fieldName) {
        return fields.get(fieldName);
    }
    
    /**
     * 获取所有字段名
     * @return 字段名集合
     */
    public Set<String> getFieldNames() {
        return fields.keySet();
    }
    
    /**
     * 检查文档是否包含指定字段
     * @param fieldName 字段名
     * @return 是否包含该字段
     */
    public boolean containsField(String fieldName) {
        return fields.containsKey(fieldName);
    }
    
    /**
     * 获取文档中的字段数量
     * @return 字段数量
     */
    public int getFieldCount() {
        return fields.size();
    }
    
    @Override
    public String toString() {
        return "Document{" +
                "fields=" + fields +
                '}';
    }
}