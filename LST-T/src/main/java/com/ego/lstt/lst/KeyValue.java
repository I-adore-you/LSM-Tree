package com.ego.lstt.lst;

public class KeyValue {
    private final String key;
    private final String value;
    private final long timestamp;

    public KeyValue(String key, String value, long timestamp) {
        this.key = key;
        this.value = value;
        this.timestamp = timestamp;
    }
    // Getters 省略...
    public String getKey() {
        return key;
    }
    public String getValue() {
        return value;
    }
    public long getTimestamp() {
        return timestamp;
    }

}