
> 多搞几个包，去实现不同的存储，比如 es， r-db ，redis

1. wal 没有实现对应的刷盘策略，目前是立刻刷盘
2. 如果 存在 一个key 在不同的 sstable？ 那每次get 的时候所有的sstable不都得遍历？
3. 现在是通过 snapshot 实现的mvcc， 每次snapshot 占用的空间计算，hbase 的mvcc 不是这样实现的吧
4. loadIndexAndBloomFilter 读两遍file
5. 加锁粒度的问题
6. 目前这个稀疏索引发挥的作用很小啊？ 没办法直接跳到指定偏移量然后读取数据？还要加载整个 sstable 文件？






