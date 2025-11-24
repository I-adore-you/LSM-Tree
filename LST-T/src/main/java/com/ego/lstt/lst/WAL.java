package com.ego.lstt.lst;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Write-Ahead Log (WAL) 实现
 * 支持多种刷盘策略：立即刷盘、批量刷盘、定时刷盘、异步刷盘
 */
public class WAL {
    private final File walFile;
    private BufferedWriter writer;
    private boolean closed = false;
    
    // 刷盘策略配置
    private FlushStrategy flushStrategy;
    private int batchSizeThreshold = 100; // 批量刷盘阈值
    private long flushIntervalMs = 100;   // 定时刷盘间隔(ms)
    private int bufferSize = 8192;        // 缓冲区大小
    
    // 批量刷盘相关
    private final AtomicInteger operationCount = new AtomicInteger(0);
    private final ReentrantLock flushLock = new ReentrantLock();
    
    // 异步刷盘相关
    private ExecutorService flushExecutor;
    private Future<?> flushFuture;
    
    // 定时刷盘相关
    private ScheduledExecutorService scheduledExecutor;
    
    /**
     * 刷盘策略枚举
     */
    public enum FlushStrategy {
        IMMEDIATE,      // 立即刷盘（默认策略）
        BATCH,          // 批量刷盘
        TIMED,          // 定时刷盘
        ASYNC           // 异步刷盘
    }

    public WAL(String walFilePath) throws IOException {
        this(walFilePath, FlushStrategy.IMMEDIATE);
    }
    
    public WAL(String walFilePath, FlushStrategy strategy) throws IOException {
        this(walFilePath, strategy, 100, 100, 8192);
    }
    
    public WAL(String walFilePath, FlushStrategy strategy, int batchSize, long flushInterval, int bufferSize) throws IOException {
        this.walFile = new File(walFilePath);
        this.flushStrategy = strategy;
        this.batchSizeThreshold = batchSize;
        this.flushIntervalMs = flushInterval;
        this.bufferSize = bufferSize;
        
        // 确保目录存在
        File parentDir = walFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs();
        }
        
        // 使用更大的缓冲区
        this.writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(walFile, true), "UTF-8"), bufferSize);
        
        // 根据策略初始化
        initializeStrategy();
    }
    
    /**
     * 根据刷盘策略初始化相关组件
     */
    private void initializeStrategy() {
        switch (flushStrategy) {
            case TIMED:
                // 初始化定时刷盘
                scheduledExecutor = Executors.newSingleThreadScheduledExecutor();
                scheduledExecutor.scheduleAtFixedRate(this::timedFlush, 
                    flushIntervalMs, flushIntervalMs, TimeUnit.MILLISECONDS);
                break;
            case ASYNC:
                // 初始化异步刷盘
                flushExecutor = Executors.newSingleThreadExecutor();
                break;
            default:
                // IMMEDIATE 和 BATCH 策略不需要额外初始化
                break;
        }
    }

    /**
     * 写入操作到WAL
     * 格式: operation,key,value,timestamp
     */
    public void write(String operation, String key, String value, long timestamp) throws IOException {
        if (closed) {
            throw new IOException("WAL is closed");
        }
        
        String line = operation + "," + key + "," + (value != null ? value : "") + "," + timestamp;
        
        flushLock.lock();
        try {
            writer.write(line);
            writer.newLine();
            
            // 根据策略决定刷盘行为
            switch (flushStrategy) {
                case IMMEDIATE:
                    writer.flush(); // 立即刷盘
                    break;
                case BATCH:
                    if (operationCount.incrementAndGet() >= batchSizeThreshold) {
                        writer.flush(); // 达到批量阈值时刷盘
                        operationCount.set(0);
                    }
                    break;
                case TIMED:
                    // 定时刷盘由定时任务处理，这里只写入缓冲区
                    break;
                case ASYNC:
                    // 异步刷盘，提交刷盘任务
                    if (flushFuture != null && !flushFuture.isDone()) {
                        flushFuture.cancel(false);
                    }
                    flushFuture = flushExecutor.submit(this::asyncFlush);
                    break;
            }
        } finally {
            flushLock.unlock();
        }
    }

    /**
     * 定时刷盘方法
     */
    private void timedFlush() {
        flushLock.lock();
        try {
            if (!closed) {
                writer.flush();
            }
        } catch (IOException e) {
            System.err.println("定时刷盘失败: " + e.getMessage());
        } finally {
            flushLock.unlock();
        }
    }
    
    /**
     * 异步刷盘方法
     */
    private void asyncFlush() {
        flushLock.lock();
        try {
            if (!closed) {
                writer.flush();
            }
        } catch (IOException e) {
            System.err.println("异步刷盘失败: " + e.getMessage());
        } finally {
            flushLock.unlock();
        }
    }
    
    /**
     * 手动强制刷盘（适用于所有策略）
     */
    public void forceFlush() throws IOException {
        flushLock.lock();
        try {
            if (!closed) {
                writer.flush();
                operationCount.set(0); // 重置批量计数器
            }
        } finally {
            flushLock.unlock();
        }
    }
    
    /**
     * 写入put操作
     */
    public void put(String key, String value) throws IOException {
        write("PUT", key, value, System.currentTimeMillis());
    }

    /**
     * 写入delete操作
     */
    public void delete(String key) throws IOException {
        write("DELETE", key, null, System.currentTimeMillis());
    }

    /**
     * 关闭WAL
     */
    public void close() throws IOException {
        flushLock.lock();
        try {
            if (!closed) {
                // 强制刷盘确保所有数据写入
                writer.flush();
                writer.close();
                closed = true;
                
                // 关闭线程池
                if (scheduledExecutor != null) {
                    scheduledExecutor.shutdown();
                    try {
                        if (!scheduledExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                            scheduledExecutor.shutdownNow();
                        }
                    } catch (InterruptedException e) {
                        scheduledExecutor.shutdownNow();
                        Thread.currentThread().interrupt();
                    }
                }
                
                if (flushExecutor != null) {
                    flushExecutor.shutdown();
                    try {
                        if (!flushExecutor.awaitTermination(5, TimeUnit.SECONDS)) {
                            flushExecutor.shutdownNow();
                        }
                    } catch (InterruptedException e) {
                        flushExecutor.shutdownNow();
                        Thread.currentThread().interrupt();
                    }
                }
                
                // 取消异步任务
                if (flushFuture != null && !flushFuture.isDone()) {
                    flushFuture.cancel(true);
                }
            }
        } finally {
            flushLock.unlock();
        }
    }

    /**
     * 清空WAL文件（在MemTable刷盘后调用）
     */
    public void clear() throws IOException {
        close();
        if (walFile.exists()) {
            Files.delete(Paths.get(walFile.getAbsolutePath()));
        }
        
        // 重新创建WAL
        flushLock.lock();
        try {
            this.writer = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(walFile, false), "UTF-8"), bufferSize);
            closed = false;
            operationCount.set(0); // 重置批量计数器
            
            // 重新初始化策略
            initializeStrategy();
        } finally {
            flushLock.unlock();
        }
    }

    /**
     * 从WAL恢复数据到MemTable
     */
    public static void recoverFromWAL(String walFilePath, MemTable memTable) throws IOException {
        File walFile = new File(walFilePath);
        if (!walFile.exists()) {
            return; // WAL文件不存在，无需恢复
        }

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(new FileInputStream(walFile), "UTF-8"))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String[] parts = line.split(",", 4);
                if (parts.length < 3) continue;

                String operation = parts[0];
                String key = parts[1];
                String value = parts.length > 2 ? parts[2] : null;

                if ("PUT".equals(operation)) {
                    memTable.put(key, value);
                } else if ("DELETE".equals(operation)) {
                    memTable.delete(key);
                }
            }
        }
    }

    /**
     * 获取当前刷盘策略
     */
    public FlushStrategy getFlushStrategy() {
        return flushStrategy;
    }
    
    /**
     * 动态切换刷盘策略
     */
    public void setFlushStrategy(FlushStrategy newStrategy) throws IOException {
        flushLock.lock();
        try {
            if (this.flushStrategy != newStrategy) {
                // 先强制刷盘确保数据安全
                writer.flush();
                
                // 关闭旧的策略相关资源
                if (scheduledExecutor != null) {
                    scheduledExecutor.shutdown();
                    scheduledExecutor = null;
                }
                if (flushExecutor != null) {
                    flushExecutor.shutdown();
                    flushExecutor = null;
                }
                
                // 设置新策略
                this.flushStrategy = newStrategy;
                operationCount.set(0);
                
                // 初始化新策略
                initializeStrategy();
            }
        } finally {
            flushLock.unlock();
        }
    }
    
    /**
     * 获取当前批量操作计数
     */
    public int getOperationCount() {
        return operationCount.get();
    }
    
    /**
     * 获取配置参数
     */
    public int getBatchSizeThreshold() {
        return batchSizeThreshold;
    }
    
    public long getFlushIntervalMs() {
        return flushIntervalMs;
    }
    
    public int getBufferSize() {
        return bufferSize;
    }
    
    /**
     * 设置配置参数
     */
    public void setBatchSizeThreshold(int threshold) {
        this.batchSizeThreshold = threshold;
    }
    
    public void setFlushIntervalMs(long interval) throws IOException {
        flushLock.lock();
        try {
            this.flushIntervalMs = interval;
            // 如果当前是定时策略，需要重新初始化
            if (flushStrategy == FlushStrategy.TIMED) {
                if (scheduledExecutor != null) {
                    scheduledExecutor.shutdown();
                }
                scheduledExecutor = Executors.newSingleThreadScheduledExecutor();
                scheduledExecutor.scheduleAtFixedRate(this::timedFlush, 
                    flushIntervalMs, flushIntervalMs, TimeUnit.MILLISECONDS);
            }
        } finally {
            flushLock.unlock();
        }
    }
    
    public File getWalFile() {
        return walFile;
    }
}

