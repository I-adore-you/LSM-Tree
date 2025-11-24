# Key更新和重复问题详解

## 问题1：多次更新相同的key，会存在同一个key在不同的SSTable文件里吗？

### 答案：是的，这是LSM-Tree的正常行为

### 详细分析

#### 场景示例

```
时间线：
T1: put("user:1001", "Alice")     → MemTable1
T2: MemTable1满了，刷盘            → SSTable1 (包含 user:1001=Alice)
T3: put("user:1001", "Bob")       → MemTable2
T4: MemTable2满了，刷盘            → SSTable2 (包含 user:1001=Bob)
T5: put("user:1001", "Charlie")   → MemTable3
T6: MemTable3满了，刷盘            → SSTable3 (包含 user:1001=Charlie)

结果：
- user:1001 存在于 SSTable1, SSTable2, SSTable3 三个文件中
- 每个文件都有不同的值和时间戳
```

### 为什么会有多个版本？

1. **SSTable是不可变的**：一旦创建就不能修改
2. **新数据写入新的SSTable**：每次刷盘都创建新的SSTable
3. **旧数据不会删除**：直到压缩时才合并

### 查询时如何处理？

```java
// 查询流程（从新到旧）
public String get(String key) {
    // 1. 先查Active MemTable
    // 2. 再查Immutable MemTable
    // 3. 最后查SSTable（从新到旧）
    for (SSTable ssTable : ssTables) {  // SSTable3 → SSTable2 → SSTable1
        String value = ssTable.get(key);
        if (value != null) {
            return value;  // 找到就返回，不需要继续查找
        }
    }
}
```

**关键点：**
- 从新到旧遍历SSTable
- **找到第一个就返回**（因为最新的在前面）
- 不需要遍历所有SSTable

**示例：**
```
查询 user:1001

SSTable3 (最新): 找到 user:1001=Charlie → 返回 "Charlie"
（不需要继续查询SSTable2和SSTable1）
```

### 压缩时如何处理？

```java
// 压缩时合并多个SSTable
TreeMap<String, KeyValue> mergedData = new TreeMap<>();

for (SSTable ssTable : oldSSTables) {
    // 读取每个SSTable的数据
    KeyValue currentKv = ...;
    
    KeyValue existingKv = mergedData.get(key);
    // 保留时间戳最大的版本
    if (existingKv == null || timestamp > existingKv.getTimestamp()) {
        mergedData.put(key, currentKv);
    }
}
```

**关键点：**
- 压缩时合并相同key的数据
- **保留时间戳最大的版本**（最新的）
- 删除旧版本

**示例：**
```
压缩 SSTable1, SSTable2, SSTable3

SSTable1: user:1001=Alice (timestamp=1000)
SSTable2: user:1001=Bob (timestamp=2000)
SSTable3: user:1001=Charlie (timestamp=3000)

合并后：
user:1001=Charlie (timestamp=3000)  // 只保留最新的
```

### 总结

- ✅ **同一个key可以存在于多个SSTable中**（这是正常的）
- ✅ **查询时从新到旧查找，找到第一个就返回**（保证返回最新值）
- ✅ **压缩时会合并，保留时间戳最大的版本**（清理旧数据）

---

## 问题2：一个key先put，后put或delete（时间比较接近的话）

### 场景A：在同一个MemTable中

#### 情况1：put → put（时间接近）

```java
// 时间线
T1: put("key1", "value1")  // timestamp=1000
T2: put("key1", "value2")  // timestamp=1001

// MemTable中的状态
skipListMap.put(key, kv);  // Map的put操作会覆盖旧值

结果：
- MemTable中只有 key1=value2 (timestamp=1001)
- value1被覆盖，不存在了
- 刷盘到SSTable时，只有 value2
```

**代码分析：**
```java
public void put(String key, String value) {
    KeyValue kv = new KeyValue(key, value, System.currentTimeMillis());
    skipListMap.put(key, kv);  // Map的put会覆盖旧值
}
```

**结论：**
- ✅ **在同一个MemTable中，后面的操作会覆盖前面的**
- ✅ **SSTable中只会有一个版本**（最新的）

#### 情况2：put → delete（时间接近）

```java
// 时间线
T1: put("key1", "value1")   // timestamp=1000
T2: delete("key1")          // timestamp=1001

// MemTable中的状态
skipListMap.put("key1", tombstone);  // 删除标记覆盖了value1

结果：
- MemTable中只有 key1=tombstone (timestamp=1001, deleted=true)
- value1被删除标记覆盖
- 刷盘到SSTable时，只有删除标记
```

**代码分析：**
```java
public void delete(String key) {
    KeyValue tombstone = KeyValue.createTombstone(key, System.currentTimeMillis());
    skipListMap.put(key, tombstone);  // 覆盖旧值
}
```

**结论：**
- ✅ **在同一个MemTable中，delete会覆盖put**
- ✅ **SSTable中只有删除标记**

### 场景B：在不同的MemTable中（时间间隔久）

#### 情况1：put → put（不同MemTable）

```
时间线：
T1: put("key1", "value1")     → MemTable1 (timestamp=1000)
T2: MemTable1满了，刷盘        → SSTable1 (key1=value1, timestamp=1000)
T3: put("key1", "value2")     → MemTable2 (timestamp=2000)
T4: MemTable2满了，刷盘        → SSTable2 (key1=value2, timestamp=2000)

结果：
- key1存在于两个SSTable中
- SSTable1: key1=value1 (timestamp=1000)
- SSTable2: key1=value2 (timestamp=2000)
```

**查询时：**
```java
// 从新到旧查找
SSTable2 (最新): 找到 key1=value2 → 返回 "value2"
（不需要查询SSTable1）
```

**压缩时：**
```java
// 合并时保留时间戳最大的
SSTable1: key1=value1 (timestamp=1000)
SSTable2: key1=value2 (timestamp=2000)

合并后：
key1=value2 (timestamp=2000)  // 只保留最新的
```

**结论：**
- ✅ **key会存在于多个SSTable中**
- ✅ **查询时返回最新的值**
- ✅ **压缩时合并，保留最新的**

#### 情况2：put → delete（不同MemTable）

```
时间线：
T1: put("key1", "value1")     → MemTable1 (timestamp=1000)
T2: MemTable1满了，刷盘        → SSTable1 (key1=value1, timestamp=1000)
T3: delete("key1")             → MemTable2 (timestamp=2000)
T4: MemTable2满了，刷盘        → SSTable2 (key1=tombstone, timestamp=2000, deleted=true)

结果：
- key1存在于两个SSTable中
- SSTable1: key1=value1 (timestamp=1000)
- SSTable2: key1=tombstone (timestamp=2000, deleted=true)
```

**查询时：**
```java
// 从新到旧查找
SSTable2 (最新): 找到 key1=tombstone → 返回 null（已删除）
（不需要查询SSTable1）
```

**压缩时：**
```java
// 合并时保留时间戳最大的
SSTable1: key1=value1 (timestamp=1000)
SSTable2: key1=tombstone (timestamp=2000, deleted=true)

合并后：
key1=tombstone (timestamp=2000, deleted=true)  // 保留删除标记
// 旧数据被删除标记覆盖
```

**结论：**
- ✅ **key会存在于多个SSTable中**
- ✅ **查询时返回null（已删除）**
- ✅ **压缩时保留删除标记，旧数据被清理**

### 完整示例

#### 示例1：同一MemTable中的覆盖

```java
SimpleLSMTree lsmTree = new SimpleLSMTree(1024, "./data");

// 快速连续操作（在同一个MemTable中）
lsmTree.put("key1", "value1");  // timestamp=1000
lsmTree.put("key1", "value2");  // timestamp=1001

// MemTable中只有 value2
// 刷盘后SSTable中只有 value2
```

#### 示例2：不同MemTable中的多版本

```java
SimpleLSMTree lsmTree = new SimpleLSMTree(50 * 1024, "./data"); // 小阈值

// 第一次写入
lsmTree.put("key1", "value1");  // MemTable1, timestamp=1000
// ... 写入足够数据触发刷盘
// SSTable1: key1=value1 (timestamp=1000)

// 第二次写入（新的MemTable）
lsmTree.put("key1", "value2");  // MemTable2, timestamp=2000
// ... 写入足够数据触发刷盘
// SSTable2: key1=value2 (timestamp=2000)

// 查询
String value = lsmTree.get("key1");  // 返回 "value2"（最新的）

// 压缩后
// 合并SSTable1和SSTable2
// 新SSTable: key1=value2 (timestamp=2000)  // 只保留最新的
```

#### 示例3：put后delete

```java
SimpleLSMTree lsmTree = new SimpleLSMTree(50 * 1024, "./data");

// 写入
lsmTree.put("key1", "value1");  // MemTable1, timestamp=1000
// ... 刷盘到SSTable1

// 删除（新的MemTable）
lsmTree.delete("key1");  // MemTable2, timestamp=2000
// ... 刷盘到SSTable2

// 查询
String value = lsmTree.get("key1");  // 返回 null（已删除）

// 压缩后
// 新SSTable: key1=tombstone (timestamp=2000, deleted=true)
// 旧数据被清理
```

## 总结

### 问题1：多次更新相同的key

**答案：**
- ✅ **是的，同一个key可以存在于多个SSTable中**
- ✅ **这是LSM-Tree的正常行为**
- ✅ **查询时从新到旧查找，返回最新的值**
- ✅ **压缩时会合并，保留时间戳最大的版本**

### 问题2：时间接近的更新

**场景A：同一MemTable中**
- ✅ **后面的操作会覆盖前面的**（Map的put操作）
- ✅ **SSTable中只会有一个版本**（最新的）

**场景B：不同MemTable中**
- ✅ **key会存在于多个SSTable中**
- ✅ **查询时返回最新的值**（从新到旧查找）
- ✅ **压缩时合并，保留时间戳最大的版本**

### 关键机制

1. **时间戳机制**：每个操作都有时间戳，用于判断新旧
2. **从新到旧查询**：保证返回最新的值
3. **压缩合并**：清理旧数据，保留最新版本
4. **删除标记**：通过tombstone标记删除，压缩时清理旧数据

### 性能影响

- **查询性能**：通常在前几个SSTable中找到，性能好
- **存储空间**：压缩前可能有重复数据，压缩后清理
- **压缩开销**：需要合并多个SSTable，但可以清理旧数据

