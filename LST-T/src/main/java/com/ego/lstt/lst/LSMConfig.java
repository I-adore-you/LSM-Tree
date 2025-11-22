package com.ego.lstt.lst;

import java.io.FileInputStream;
import java.io.IOException;
import java.util.Properties;

/**
 * LSM-Tree配置管理类
 * 支持从配置文件或系统属性读取配置
 */
public class LSMConfig {
    private static final String CONFIG_FILE = "lsm-tree.properties";
    
    // 默认配置值
    private static final long DEFAULT_MEMTABLE_THRESHOLD = 10 * 1024 * 1024; // 10MB
    private static final String DEFAULT_DATA_DIR = "./data";
    private static final int DEFAULT_COMPACTION_THRESHOLD = 3;
    private static final int DEFAULT_SPARSE_INDEX_INTERVAL = 10;
    private static final double DEFAULT_BLOOM_FILTER_FALSE_POSITIVE_RATE = 0.01;

    private final long memTableThreshold;
    private final String dataDir;
    private final int compactionThreshold;
    private final int sparseIndexInterval;
    private final double bloomFilterFalsePositiveRate;

    public LSMConfig() {
        Properties props = loadProperties();
        
        this.memTableThreshold = getLongProperty(props, "lsm.memtable.threshold", DEFAULT_MEMTABLE_THRESHOLD);
        this.dataDir = getStringProperty(props, "lsm.data.dir", DEFAULT_DATA_DIR);
        this.compactionThreshold = getIntProperty(props, "lsm.compaction.threshold", DEFAULT_COMPACTION_THRESHOLD);
        this.sparseIndexInterval = getIntProperty(props, "lsm.sparse.index.interval", DEFAULT_SPARSE_INDEX_INTERVAL);
        this.bloomFilterFalsePositiveRate = getDoubleProperty(props, "lsm.bloom.filter.false.positive.rate", 
                DEFAULT_BLOOM_FILTER_FALSE_POSITIVE_RATE);
    }

    private Properties loadProperties() {
        Properties props = new Properties();
        
        // 1. 尝试从类路径加载配置文件
        try (FileInputStream fis = new FileInputStream(CONFIG_FILE)) {
            props.load(fis);
        } catch (IOException e) {
            // 配置文件不存在，使用默认值
        }
        
        // 2. 系统属性覆盖配置文件
        for (String key : props.stringPropertyNames()) {
            String systemValue = System.getProperty(key);
            if (systemValue != null) {
                props.setProperty(key, systemValue);
            }
        }
        
        return props;
    }

    private long getLongProperty(Properties props, String key, long defaultValue) {
        String value = props.getProperty(key);
        if (value != null) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException e) {
                // 使用默认值
            }
        }
        // 也检查系统属性
        String sysValue = System.getProperty(key);
        if (sysValue != null) {
            try {
                return Long.parseLong(sysValue);
            } catch (NumberFormatException e) {
                // 使用默认值
            }
        }
        return defaultValue;
    }

    private int getIntProperty(Properties props, String key, int defaultValue) {
        String value = props.getProperty(key);
        if (value != null) {
            try {
                return Integer.parseInt(value);
            } catch (NumberFormatException e) {
                // 使用默认值
            }
        }
        String sysValue = System.getProperty(key);
        if (sysValue != null) {
            try {
                return Integer.parseInt(sysValue);
            } catch (NumberFormatException e) {
                // 使用默认值
            }
        }
        return defaultValue;
    }

    private double getDoubleProperty(Properties props, String key, double defaultValue) {
        String value = props.getProperty(key);
        if (value != null) {
            try {
                return Double.parseDouble(value);
            } catch (NumberFormatException e) {
                // 使用默认值
            }
        }
        String sysValue = System.getProperty(key);
        if (sysValue != null) {
            try {
                return Double.parseDouble(sysValue);
            } catch (NumberFormatException e) {
                // 使用默认值
            }
        }
        return defaultValue;
    }

    private String getStringProperty(Properties props, String key, String defaultValue) {
        String value = props.getProperty(key);
        if (value != null) {
            return value;
        }
        String sysValue = System.getProperty(key);
        return sysValue != null ? sysValue : defaultValue;
    }

    // Getters
    public long getMemTableThreshold() {
        return memTableThreshold;
    }

    public String getDataDir() {
        return dataDir;
    }

    public int getCompactionThreshold() {
        return compactionThreshold;
    }

    public int getSparseIndexInterval() {
        return sparseIndexInterval;
    }

    public double getBloomFilterFalsePositiveRate() {
        return bloomFilterFalsePositiveRate;
    }
}

