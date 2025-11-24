package com.ego.lstt.es;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;

/**
 * SegmentWriter类 - 负责将Segment写入到磁盘
 * 实现Lucene中Segment持久化的简化版本
 */
public class SegmentWriter {
    private static final Logger logger = Logger.getLogger(SegmentWriter.class.getName());
    
    private final Path segmentDirectory;
    
    public SegmentWriter(String dataDirectory) {
        // 初始化segment目录
        try {
            this.segmentDirectory = Paths.get(dataDirectory);
            Files.createDirectories(segmentDirectory);
            logger.info("Segment directory initialized: " + segmentDirectory);
        } catch (IOException e) {
            throw new RuntimeException("Failed to initialize segment directory", e);
        }
    }
    
    /**
     * 将Segment写入到磁盘
     * @param segment 要写入的Segment
     * @return 写入的文件路径
     */
    public Path writeSegment(Segment segment) {
        logger.info("Starting to write segment: " + segment.getName());
        
        // 创建segment文件路径
        Path segmentPath = segmentDirectory.resolve(segment.getName() + ".seg");
        
        try (ObjectOutputStream oos = new ObjectOutputStream(
                new BufferedOutputStream(Files.newOutputStream(segmentPath)))) {
            
            // 写入segment元数据
            oos.writeUTF(segment.getName());
            oos.writeInt(segment.getDocCount());
            
            // 写入文档数据
            writeDocuments(oos, segment);
            
            // 写入倒排索引数据
            writeInvertedIndex(oos, segment);
            
            logger.info("Segment written successfully: " + segmentPath);
            return segmentPath;
            
        } catch (IOException e) {
            logger.severe("Failed to write segment: " + e.getMessage());
            throw new RuntimeException("Failed to write segment to disk", e);
        }
    }
    
    /**
     * 写入文档数据
     */
    private void writeDocuments(ObjectOutputStream oos, Segment segment) throws IOException {
        Set<String> docIds = segment.getAllDocIds();
        oos.writeInt(docIds.size());
        
        for (String docId : docIds) {
            Document doc = segment.getDocument(docId);
            if (doc != null) {
                oos.writeUTF(docId);
                writeDocument(oos, doc);
            }
        }
    }
    
    /**
     * 写入单个文档
     */
    private void writeDocument(ObjectOutputStream oos, Document doc) throws IOException {
        Set<String> fieldNames = doc.getFieldNames();
        oos.writeInt(fieldNames.size());
        
        for (String fieldName : fieldNames) {
            oos.writeUTF(fieldName);
            oos.writeUTF(doc.getField(fieldName));
        }
    }
    
    /**
     * 写入倒排索引数据
     */
    private void writeInvertedIndex(ObjectOutputStream oos, Segment segment) throws IOException {
        // 获取所有字段
        Set<String> fieldNames = segment.getFieldNames();
        oos.writeInt(fieldNames.size());
        
        for (String fieldName : fieldNames) {
            oos.writeUTF(fieldName);
            
            // 对于每个字段，我们需要模拟获取所有term的posting list
            // 注意：这里需要修改Segment类，添加获取字段所有term的方法
            // 为了演示，我们暂时跳过具体实现，在实际使用时需要补充
            oos.writeInt(0); // 临时写0，表示该字段没有term
        }
    }
    
    /**
     * 从磁盘读取Segment
     * @param segmentPath segment文件路径
     * @return 读取的Segment对象
     */
    public Segment readSegment(Path segmentPath) {
        logger.info("Reading segment from: " + segmentPath);
        
        try (ObjectInputStream ois = new ObjectInputStream(
                new BufferedInputStream(Files.newInputStream(segmentPath)))) {
            
            // 读取segment元数据
            String name = ois.readUTF();
            int docCount = ois.readInt();
            
            Segment segment = new Segment(name);
            
            // 读取文档数据
            readDocuments(ois, segment);
            
            // 读取倒排索引数据
            readInvertedIndex(ois, segment);
            
            logger.info("Segment read successfully: " + name + " with " + docCount + " documents");
            return segment;
            
        } catch (IOException | ClassNotFoundException e) {
            logger.severe("Failed to read segment: " + e.getMessage());
            throw new RuntimeException("Failed to read segment from disk", e);
        }
    }
    
    /**
     * 读取文档数据
     */
    private void readDocuments(ObjectInputStream ois, Segment segment) throws IOException, ClassNotFoundException {
        int docCount = ois.readInt();
        
        for (int i = 0; i < docCount; i++) {
            int docId = ois.readInt();
            Document doc = readDocument(ois);
            
            // 注意：这里需要修改Segment类，添加直接设置docId的方法
            // 为了演示，我们暂时跳过具体实现
        }
    }
    
    /**
     * 读取单个文档
     */
    private Document readDocument(ObjectInputStream ois) throws IOException {
        Document doc = new Document();
        int fieldCount = ois.readInt();
        
        for (int i = 0; i < fieldCount; i++) {
            String fieldName = ois.readUTF();
            String fieldValue = ois.readUTF();
            doc.addField(fieldName, fieldValue);
        }
        
        return doc;
    }
    
    /**
     * 读取倒排索引数据
     */
    private void readInvertedIndex(ObjectInputStream ois, Segment segment) throws IOException {
        int fieldCount = ois.readInt();
        
        for (int i = 0; i < fieldCount; i++) {
            String fieldName = ois.readUTF();
            int termCount = ois.readInt();
            
            // 暂时跳过term读取，实际使用时需要实现
        }
    }
    
    /**
     * 列出所有的segment文件
     * @return segment文件路径列表
     */
    public List<Path> listSegments() {
        List<Path> segments = new ArrayList<>();
        
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(segmentDirectory, "*.seg")) {
            for (Path entry : stream) {
                segments.add(entry);
            }
        } catch (IOException e) {
            logger.severe("Failed to list segments: " + e.getMessage());
            throw new RuntimeException("Failed to list segment files", e);
        }
        
        return segments;
    }
}