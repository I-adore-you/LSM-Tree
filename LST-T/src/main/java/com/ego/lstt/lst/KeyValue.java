package com.ego.lstt.lst;

public class KeyValue {
    private final String key;
    private final String value;
    private final long timestamp;
    private final boolean deleted; // 删除标记（Tombstone）

    public KeyValue(String key, String value, long timestamp) {
        this(key, value, timestamp, false);
    }

    public KeyValue(String key, String value, long timestamp, boolean deleted) {
        this.key = key;
        this.value = value;
        this.timestamp = timestamp;
        this.deleted = deleted;
    }

    // 创建一个删除标记
    public static KeyValue createTombstone(String key, long timestamp) {
        return new KeyValue(key, null, timestamp, true);
    }

    public String getKey() {
        return key;
    }

    public String getValue() {
        return value;
    }

    public long getTimestamp() {
        return timestamp;
    }

    public boolean isDeleted() {
        return deleted;
    }

    @Override
    public String toString() {
        return "KeyValue{key='" + key + "', value='" + value + "', timestamp=" + timestamp + ", deleted=" + deleted + "}";
    }
}