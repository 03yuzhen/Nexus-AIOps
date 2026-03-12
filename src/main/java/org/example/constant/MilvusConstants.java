package org.example.constant;

/**
 * 定义向量数据库的表名、字段长度、向量维度（豆包模型1024维）
 */
public class MilvusConstants {
    /** Milvus数据库名称 */
    public static final String MILVUS_DB_NAME = "default";

    /** Milvus集合(表)名称，用于存储业务数据 */
    public static final String MILVUS_COLLECTION_NAME = "biz";
    public static final int VECTOR_DIM = 1024;  // 模型返回1024维向量

    /** ID字段最大长度，单位：字符 */
    public static final int ID_MAX_LENGTH = 256;

    /** 内容字段最大长度，单位：字符 */
    public static final int CONTENT_MAX_LENGTH = 8192;

    /** 默认分片数量，用于分布式存储 */
    public static final int DEFAULT_SHARD_NUMBER = 2;

    /**
     * 私有构造函数
     * 防止实例化常量类
     */
    private MilvusConstants() {}
}
