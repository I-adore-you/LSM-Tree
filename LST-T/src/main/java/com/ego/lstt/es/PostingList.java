package com.ego.lstt.es;

import java.util.*;

/**
 * PostingList类 - 倒排索引的核心组件
 * 用于存储一个词项（term）在哪些文档中出现，以及在文档中的位置信息
 * 这是Lucene中倒排索引概念的简化实现
 */
public class PostingList {
    // 词项（term）
    private final String term;
    
    // 文档ID到位置列表的映射
    private final Map<String, List<Integer>> postings;
    
    // 文档频率（词项出现在多少个文档中）
    private int docFreq;
    
    // 总词频（词项在所有文档中出现的总次数）
    private int totalFreq;
    
    public PostingList(String term) {
        this.term = term;
        this.postings = new HashMap<>();
        this.docFreq = 0;
        this.totalFreq = 0;
    }
    
    /**
     * 添加一个词项出现的位置信息
     * @param docId 文档ID
     * @param position 词项在文档中的位置
     */
    public void addPosition(String docId, int position) {
        postings.computeIfAbsent(docId, k -> {
            docFreq++;
            return new ArrayList<>();
        }).add(position);
        totalFreq++;
    }
    
    /**
     * 获取包含该词项的所有文档ID
     * @return 文档ID集合
     */
    public Set<String> getDocIds() {
        return new HashSet<>(postings.keySet());
    }
    
    /**
     * 获取词项在指定文档中的位置列表
     * @param docId 文档ID
     * @return 位置列表，如果文档中不存在该词项则返回null
     */
    public List<Integer> getPositions(String docId) {
        return postings.get(docId);
    }
    
    /**
     * 获取文档频率（词项出现在多少个文档中）
     * @return 文档频率
     */
    public int getDocFreq() {
        return docFreq;
    }
    
    /**
     * 获取总词频（词项在所有文档中出现的总次数）
     * @return 总词频
     */
    public int getTotalFreq() {
        return totalFreq;
    }
    
    /**
     * 获取词项
     * @return 词项
     */
    public String getTerm() {
        return term;
    }
    
    /**
     * 检查词项是否在指定文档中出现
     * @param docId 文档ID
     * @return 是否出现
     */
    public boolean containsDoc(String docId) {
        return postings.containsKey(docId);
    }
    
    @Override
    public String toString() {
        return "PostingList{" +
                "term='" + term + '\'' +
                ", docFreq=" + docFreq +
                ", totalFreq=" + totalFreq +
                ", postings=" + postings +
                '}';
    }
}