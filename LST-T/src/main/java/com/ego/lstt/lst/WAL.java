package com.ego.lstt.lst;

import java.io.*;
import java.nio.file.Files;
import java.nio.file.Paths;

/**
 * Write-Ahead Log (WAL) 实现
 * 在数据写入MemTable之前先写入WAL，确保数据持久化
 */
public class WAL {
    private final File walFile;
    private BufferedWriter writer;
    private boolean closed = false;

    public WAL(String walFilePath) throws IOException {
        this.walFile = new File(walFilePath);
        // 确保目录存在
        File parentDir = walFile.getParentFile();
        if (parentDir != null && !parentDir.exists()) {
            parentDir.mkdirs();
        }
        // 以追加模式打开
        this.writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(walFile, true), "UTF-8"));
    }

    /**
     * 写入操作到WAL
     * 格式: operation,key,value,timestamp
     */
    public synchronized void write(String operation, String key, String value, long timestamp) throws IOException {
        if (closed) {
            throw new IOException("WAL is closed");
        }
        String line = operation + "," + key + "," + (value != null ? value : "") + "," + timestamp;
        writer.write(line);
        writer.newLine();
        writer.flush(); // 立即刷新，确保数据持久化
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
    public synchronized void close() throws IOException {
        if (!closed) {
            writer.close();
            closed = true;
        }
    }

    /**
     * 清空WAL文件（在MemTable刷盘后调用）
     */
    public synchronized void clear() throws IOException {
        close();
        if (walFile.exists()) {
            Files.delete(Paths.get(walFile.getAbsolutePath()));
        }
        // 重新创建WAL
        this.writer = new BufferedWriter(
                new OutputStreamWriter(new FileOutputStream(walFile, false), "UTF-8"));
        closed = false;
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

    public File getWalFile() {
        return walFile;
    }
}

