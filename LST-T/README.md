# LSM-Tree 学习项目

这是一个用于学习LSM-Tree（Log-Structured Merge-Tree）数据结构的Java实现项目。

## 项目结构

```
LST-T/
├── src/main/java/com/ego/lstt/lst/
│   ├── SimpleLSMTree.java    # LSM-Tree主类
│   ├── MemTable.java          # 内存表实现
│   ├── SSTable.java           # 磁盘表实现
│   ├── CompactionManager.java # 压缩管理器
│   ├── WAL.java               # 预写日志
│   ├── BloomFilter.java       # 布隆过滤器
│   ├── KeyValue.java          # 键值对数据模型
│   ├── LSMConfig.java         # 配置管理
│   └── LSMTest.java           # 测试类
└── LSM-Tree流程图.md          # 详细流程图文档
```

## 快速开始

### 基本使用

```java
// 使用配置类
LSMConfig config = new LSMConfig();
SimpleLSMTree lsmTree = new SimpleLSMTree(config);

// 写入数据
lsmTree.put("key1", "value1");

// 读取数据
String value = lsmTree.get("key1");

// 删除数据
lsmTree.delete("key1");

// 关闭
lsmTree.close();
```

### 运行测试

```bash
# 运行测试类
java com.ego.lstt.lst.LSMTest

# 或使用Maven
mvn test
```

## 核心流程概览

### 写入流程（Put）

```
put(key, value)
    ↓
1. 写入WAL (持久化日志)
    ↓
2. 写入MemTable (内存表)
    ↓
3. 检查MemTable是否满
    ├─ 未满 → 结束
    └─ 已满 → 触发刷盘
```

### 读取流程（Get）

```
get(key)
    ↓
1. 在MemTable中查找
    ├─ 找到 → 返回结果
    └─ 未找到 → 继续
    ↓
2. 遍历SSTable列表（从新到旧）
    ├─ 布隆过滤器快速判断
    ├─ 稀疏索引定位
    └─ 顺序扫描查找
    ↓
3. 找到或返回null
```

### 刷盘流程（Flush）

```
MemTable已满
    ↓
1. 获取MemTable快照
    ↓
2. 创建SSTable
    ├─ 建立稀疏索引
    ├─ 创建布隆过滤器
    └─ 写入数据文件
    ↓
3. 添加到SSTable列表
    ↓
4. 清空MemTable和WAL
    ↓
5. 检查是否需要压缩
```

### 压缩流程（Compaction）

```
SSTable数量超过阈值
    ↓
1. 选择要压缩的SSTable
    ↓
2. 读取并归并排序
    ↓
3. 去重（保留最新版本）
    ↓
4. 写入新SSTable
    ↓
5. 删除旧SSTable文件
```

## 核心特性

- ✅ **MemTable**: 内存中的有序表，使用SkipList实现
- ✅ **SSTable**: 磁盘上的不可变有序文件
- ✅ **WAL**: 预写日志，保证数据持久化
- ✅ **布隆过滤器**: 快速判断key是否存在
- ✅ **稀疏索引**: 减少内存占用，提升查询效率
- ✅ **压缩合并**: 自动合并SSTable，减少文件数量
- ✅ **删除标记**: 支持逻辑删除（Tombstone）
- ✅ **崩溃恢复**: 从WAL恢复数据

## 详细文档

查看 [LSM-Tree流程图.md](./LSM-Tree流程图.md) 了解详细的流程图和实现细节。

## 配置说明

可以通过 `lsm-tree.properties` 文件或系统属性配置：

```properties
# MemTable大小阈值（字节）
lsm.memtable.threshold=10485760

# 数据目录
lsm.data.dir=./data

# 压缩阈值
lsm.compaction.threshold=3

# 稀疏索引间隔
lsm.sparse.index.interval=10

# 布隆过滤器误判率
lsm.bloom.filter.false.positive.rate=0.01
```

## 学习要点

这个实现涵盖了LSM-Tree的核心思想：

1. **写入优化**: 所有写入先到内存，批量刷盘
2. **读取优化**: 从新到旧查找，使用布隆过滤器过滤
3. **压缩策略**: 定期合并SSTable，减少文件数量
4. **持久化**: WAL保证数据不丢失

## 与生产系统的差距

相比HBase等生产系统，当前实现缺少：

- 分层压缩策略（Leveled Compaction）
- 高效二进制文件格式
- 缓存机制
- 范围查询支持
- 分布式架构

但核心思路已经完整实现，适合学习理解LSM-Tree的工作原理。

