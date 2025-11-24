package com.ego.lstt.lst;

import java.io.IOException;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * LSM-Tree 多实例管理器
 * 参考HBase、RocksDB等系统的实现，支持在一个JVM进程中管理多个LSM-Tree实例
 * 
 * 使用场景：
 * - 多租户系统：每个租户一个实例
 * - 数据分片：不同分片使用不同实例
 * - 数据隔离：不同业务使用不同实例
 * 
 * 示例：
 * <pre>
 * LSMTreeManager manager = new LSMTreeManager(baseConfig, "./data");
 * 
 * // 获取不同命名空间的实例
 * SimpleLSMTree userData = manager.getInstance("user");
 * SimpleLSMTree orderData = manager.getInstance("order");
 * 
 * // 使用
 * userData.put("key1", "value1");
 * orderData.put("key1", "value1");
 * 
 * // 关闭所有实例
 * manager.closeAll();
 * </pre>
 */
public class LSMTreeManager {
    
    // 存储所有LSM-Tree实例，key为命名空间（namespace）
    private final Map<String, SimpleLSMTree> instances = new ConcurrentHashMap<>();
    
    // 基础配置
    private final LSMConfig baseConfig;
    private final String baseDataDir;
    
    /**
     * 构造函数
     * @param baseConfig 基础配置
     * @param baseDataDir 基础数据目录
     */
    public LSMTreeManager(LSMConfig baseConfig, String baseDataDir) {
        this.baseConfig = baseConfig;
        this.baseDataDir = baseDataDir;
        
        SimpleLogger.info("LSMTreeManager initialized with baseDataDir: " + baseDataDir);
    }
    
    /**
     * 构造函数（使用默认配置）
     * @param baseDataDir 基础数据目录
     */
    public LSMTreeManager(String baseDataDir) {
        this(new LSMConfig(), baseDataDir);
    }
    
    /**
     * 获取或创建LSM-Tree实例
     * @param namespace 命名空间（用于数据隔离）
     * @return LSM-Tree实例
     */
    public SimpleLSMTree getInstance(String namespace) {
        return instances.computeIfAbsent(namespace, this::createInstance);
    }
    
    /**
     * 创建新的LSM-Tree实例
     */
    private SimpleLSMTree createInstance(String namespace) {
        try {
            SimpleLogger.info("Creating new LSM-Tree instance for namespace: " + namespace);
            
            // 为每个实例创建独立的配置
            LSMConfig instanceConfig = createConfigForNamespace(namespace);
            
            // 创建实例
            SimpleLSMTree instance = new SimpleLSMTree(instanceConfig);
            
            SimpleLogger.info("LSM-Tree instance created for namespace: " + namespace);
            return instance;
        } catch (IOException e) {
            SimpleLogger.error("Failed to create LSM-Tree instance for namespace: " + namespace, e);
            throw new RuntimeException("Failed to create LSM-Tree instance", e);
        }
    }
    
    /**
     * 为命名空间创建配置
     */
    private LSMConfig createConfigForNamespace(String namespace) {
        return new LSMConfig() {
            @Override
            public long getMemTableThreshold() {
                return baseConfig.getMemTableThreshold();
            }
            
            @Override
            public String getDataDir() {
                // 每个命名空间有独立的数据目录
                return baseDataDir + "/" + namespace;
            }
            
            @Override
            public int getCompactionThreshold() {
                return baseConfig.getCompactionThreshold();
            }
            
            @Override
            public int getSparseIndexInterval() {
                return baseConfig.getSparseIndexInterval();
            }
            
            @Override
            public double getBloomFilterFalsePositiveRate() {
                return baseConfig.getBloomFilterFalsePositiveRate();
            }
        };
    }
    
    /**
     * 移除并关闭LSM-Tree实例
     * @param namespace 命名空间
     */
    public void removeInstance(String namespace) {
        SimpleLSMTree instance = instances.remove(namespace);
        if (instance != null) {
            try {
                instance.close();
                SimpleLogger.info("LSM-Tree instance removed and closed for namespace: " + namespace);
            } catch (IOException e) {
                SimpleLogger.error("Error closing LSM-Tree instance for namespace: " + namespace, e);
            }
        }
    }
    
    /**
     * 检查实例是否存在
     * @param namespace 命名空间
     * @return 是否存在
     */
    public boolean hasInstance(String namespace) {
        return instances.containsKey(namespace);
    }
    
    /**
     * 获取所有命名空间
     * @return 命名空间集合
     */
    public Set<String> getAllNamespaces() {
        return instances.keySet();
    }
    
    /**
     * 获取实例数量
     * @return 实例数量
     */
    public int getInstanceCount() {
        return instances.size();
    }
    
    /**
     * 关闭所有实例并清理资源
     */
    public void closeAll() throws IOException {
        SimpleLogger.info("Closing all LSM-Tree instances (count: " + instances.size() + ")...");
        
        // 关闭所有实例
        IOException firstException = null;
        for (Map.Entry<String, SimpleLSMTree> entry : instances.entrySet()) {
            try {
                entry.getValue().close();
                SimpleLogger.info("Closed instance for namespace: " + entry.getKey());
            } catch (IOException e) {
                SimpleLogger.error("Error closing instance for namespace: " + entry.getKey(), e);
                if (firstException == null) {
                    firstException = e;
                }
            }
        }
        
        instances.clear();
        SimpleLogger.info("All LSM-Tree instances closed");
        
        if (firstException != null) {
            throw firstException;
        }
    }
    
    /**
     * 获取指定命名空间的实例（如果不存在返回null）
     * @param namespace 命名空间
     * @return LSM-Tree实例，如果不存在返回null
     */
    public SimpleLSMTree getInstanceIfExists(String namespace) {
        return instances.get(namespace);
    }
}

