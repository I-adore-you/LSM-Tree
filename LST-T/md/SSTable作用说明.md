# SSTable 的作用详解

## 什么是 SSTable？

**SSTable**（Sorted String Table，有序字符串表）是LSM-Tree架构中的核心组件，它是**磁盘上的不可变有序文件**，用于持久化存储从MemTable刷写下来的数据。

## SSTable 的核心作用

### 1. **持久化存储** - 将内存数据保存到磁盘

```
MemTable (内存) → 刷盘 → SSTable (磁盘)
```

**为什么需要持久化？**
- 内存容量有限，无法存储所有数据
- 内存数据在断电后会丢失
- 需要将数据永久保存到磁盘

**示例：**
```java
// MemTable满了（比如达到10MB）
if (memTable.isFull()) {
    // 将MemTable中的数据刷写到磁盘，形成SSTable
    SSTable newSSTable = SSTable.flushFromMemTableSnapshot(snapshot, "sstable");
}
```

### 2. **有序存储** - 按key排序，便于查询

SSTable中的数据按照key的字典序排序存储，这使得：
- **二分查找成为可能**：可以快速定位数据
- **范围查询更高效**：相邻的key在物理上也是相邻的
- **压缩更高效**：有序数据压缩率更高

**文件格式示例：**
```
key1,value1,1234567890,false
key2,value2,1234567891,false
key3,value3,1234567892,false
...
```

### 3. **不可变性** - 写入后不再修改

SSTable一旦创建就是**只读的**，不会被修改。这带来以下好处：

- **简化并发控制**：不需要加锁保护
- **提高读取性能**：可以安全地并发读取
- **简化崩溃恢复**：文件不会被部分写入破坏

**修改数据的流程：**
```
旧数据在SSTable中 → 新数据写入MemTable → MemTable刷盘 → 新SSTable
                                    ↓
                              读取时优先返回新数据
```

### 4. **查询支持** - 提供高效的查询能力

SSTable通过以下机制支持高效查询：

#### a) 布隆过滤器（Bloom Filter）
```java
// 快速判断key是否可能存在
if (!bloomFilter.mightContain(key)) {
    return null; // 确定不存在，无需读取文件
}
```
- **作用**：快速过滤不存在的key，避免不必要的磁盘I/O
- **优势**：内存占用小，查询速度快

#### b) 稀疏索引（Sparse Index）
```java
// 稀疏索引：每隔10个key建立一个索引点
sparseIndex.put(key, fileOffset); // key → 文件偏移量
```
- **作用**：快速定位到key所在的大致位置
- **优势**：减少内存占用，同时保持查询效率

#### c) 顺序扫描
```java
// 从索引点开始顺序扫描
scanFromPosition(startKey, targetKey);
```
- **作用**：在索引定位的范围内顺序查找
- **优势**：利用磁盘顺序读取的高性能

### 5. **数据版本管理** - 通过时间戳保留历史版本

SSTable中每个数据都带有时间戳：
```
key,value,timestamp,deleted
```

**作用：**
- 保留数据的多个版本
- 在压缩时保留最新版本
- 支持时间点查询（虽然当前实现未支持）

## SSTable 在 LSM-Tree 架构中的位置

```
┌─────────────────────────────────────────────────┐
│            LSM-Tree 架构                         │
│                                                 │
│  ┌──────────┐                                 │
│  │ MemTable │  ← 写入操作                     │
│  │ (内存)    │                                 │
│  └────┬──────┘                                 │
│       │ 满时刷盘                                │
│       ▼                                         │
│  ┌──────────┐                                 │
│  │ SSTable  │  ← 持久化存储                   │
│  │ (磁盘)    │                                 │
│  └────┬──────┘                                 │
│       │ 查询时读取                               │
│       ▼                                         │
│  ┌──────────┐                                 │
│  │ 用户查询  │                                 │
│  └──────────┘                                 │
└─────────────────────────────────────────────────┘
```

## SSTable 的工作流程

### 写入流程（MemTable → SSTable）

```
1. MemTable满了
   ↓
2. 获取MemTable快照（不可变副本）
   ↓
3. 创建SSTable文件
   ├─ 建立稀疏索引（每10个key一个索引点）
   ├─ 创建布隆过滤器
   └─ 按key排序写入数据
   ↓
4. 添加到SSTable列表（新的在最前面）
   ↓
5. 清空MemTable，准备接收新数据
```

### 读取流程（SSTable → 用户）

```
1. 用户查询key
   ↓
2. 先在MemTable中查找
   ├─ 找到 → 返回
   └─ 未找到 → 继续
   ↓
3. 遍历SSTable列表（从新到旧）
   ├─ 布隆过滤器快速判断
   ├─ 稀疏索引定位
   └─ 顺序扫描查找
   ↓
4. 找到或返回null
```

### 压缩流程（多个SSTable → 新SSTable）

```
1. SSTable数量超过阈值
   ↓
2. 选择多个旧SSTable
   ↓
3. 读取并归并排序
   ↓
4. 去重（保留最新版本）
   ↓
5. 写入新SSTable
   ↓
6. 删除旧SSTable文件
```

## SSTable 的特点总结

### ✅ 优点

1. **持久化**：数据安全存储在磁盘上
2. **有序性**：按key排序，查询高效
3. **不可变性**：简化并发控制
4. **查询优化**：布隆过滤器 + 稀疏索引
5. **批量写入**：MemTable批量刷盘，写入性能高

### ⚠️ 限制

1. **只读**：不能直接修改，需要重新写入
2. **查询延迟**：需要磁盘I/O，比内存慢
3. **文件数量**：可能产生多个SSTable，需要压缩

## 实际代码示例

### 创建SSTable

```java
// 从MemTable快照创建SSTable
public static SSTable flushFromMemTableSnapshot(
    Map<String, KeyValue> snapshot, 
    String baseFilename
) throws IOException {
    // 1. 创建文件
    File sstFile = new File(baseFilename + "_" + System.currentTimeMillis() + ".sst");
    
    // 2. 建立索引和布隆过滤器
    Map<String, Long> sparseIndex = new HashMap<>();
    BloomFilter bloomFilter = new BloomFilter(snapshot.size(), 0.01);
    
    // 3. 写入数据（已按key排序）
    for (KeyValue kv : snapshot.values()) {
        // 建立稀疏索引
        if (count % 10 == 0) {
            sparseIndex.put(kv.getKey(), offset);
        }
        // 添加到布隆过滤器
        bloomFilter.add(kv.getKey());
        // 写入数据
        writer.write(kv.getKey() + "," + kv.getValue() + "," + ...);
    }
    
    return new SSTable(sstFile);
}
```

### 从SSTable查询

```java
public String get(String key) throws IOException {
    // 1. 布隆过滤器快速判断
    if (!bloomFilter.mightContain(key)) {
        return null; // 确定不存在
    }
    
    // 2. 稀疏索引定位
    String startKey = findStartKey(key);
    
    // 3. 顺序扫描
    return scanFromPosition(startKey, key);
}
```

## 为什么需要多个SSTable？

在LSM-Tree中，通常会有**多个SSTable**：

```
SSTable列表：
[SSTable0] ← 最新的（从最新的MemTable刷写）
[SSTable1] ← 较旧的
[SSTable2] ← 更旧的
...
```

**原因：**
1. **MemTable会多次刷盘**：每次刷盘产生一个新的SSTable
2. **压缩是异步的**：不会立即压缩，允许有多个SSTable
3. **查询时从新到旧**：优先查找最新的数据

**问题：**
- 多个SSTable可能导致查询需要扫描多个文件
- 需要定期压缩合并，减少文件数量

## 总结

SSTable是LSM-Tree的核心组件，它的主要作用是：

1. **持久化存储**：将内存数据保存到磁盘
2. **有序存储**：按key排序，便于查询
3. **不可变设计**：简化并发控制
4. **高效查询**：通过布隆过滤器和稀疏索引优化
5. **版本管理**：通过时间戳管理数据版本

**核心思想：**
- 写入时：数据先到内存（MemTable），满时批量刷盘到SSTable
- 读取时：先在内存查找，再到SSTable查找（从新到旧）
- 压缩时：定期合并多个SSTable，减少文件数量

这种设计使得LSM-Tree能够：
- **写入性能高**：批量写入，顺序I/O
- **查询性能可接受**：通过索引和过滤器优化
- **存储空间高效**：压缩合并减少冗余

