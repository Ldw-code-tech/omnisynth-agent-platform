package com.omnisynth.knowledge.vector;

import java.util.List;

/**
 * 向量集合操作抽象（T-M17-10）。
 *
 * <p>把向量库操作收敛为五个动作：建集合、写入、删除、检索、健康探测。
 * 一期内存实现与 Milvus 实现共用本接口，业务层只依赖本接口，
 * 因此「切换到 Milvus」不需要改动知识库服务与检索链路。</p>
 *
 * <p>约定：向量主键与 MySQL 切片主键一致（{@code chunk.id}），
 * 这样删除同步、重建索引都可以按主键精确操作，避免孤儿向量。</p>
 */
public interface VectorStore {

    /** 后端标识：memory / milvus */
    String backend();

    /** 后端当前是否可用（Milvus 不可达时返回 false，由装配层降级到 memory） */
    boolean available();

    /**
     * 确保集合存在。
     *
     * @param collection 集合名
     * @param dimension  向量维度
     */
    void ensureCollection(String collection, int dimension);

    /**
     * 批量写入或覆盖向量。
     *
     * @param collection 集合名
     * @param vectors    向量条目（主键 + 向量 + 文本 + 元数据）
     */
    void upsert(String collection, List<VectorEntry> vectors);

    /**
     * 按主键删除。
     *
     * @param collection 集合名
     * @param ids        向量主键列表
     */
    void delete(String collection, List<String> ids);

    /**
     * 相似度检索。
     *
     * @param collection 集合名
     * @param vector     查询向量
     * @param topK       返回条数
     * @param kbId       可选过滤：仅返回该知识库的向量
     * @return 命中条目，按相似度降序
     */
    List<VectorHit> search(String collection, float[] vector, int topK, String kbId);

    /** 删除集合（知识库删除时调用） */
    void dropCollection(String collection);

    /** 集合内条目数，用于统计与健康检查 */
    long count(String collection);

    /**
     * 向量条目：主键 + 向量 + 文本 + 元数据。
     *
     * @param id       主键（等于切片 ID）
     * @param vector   向量
     * @param text     切片正文（Milvus 侧可回传，减少回表）
     * @param kbId     知识库 ID（过滤条件）
     * @param docId    文档 ID（溯源）
     * @param docName  文档名
     * @param chunkNo  切片序号
     */
    record VectorEntry(String id, float[] vector, String text, String kbId,
                       String docId, String docName, int chunkNo) {
    }

    /**
     * 检索命中。
     *
     * @param id     主键
     * @param score  相似度（0~1，越大越相近）
     * @param entry  元数据（可能为 null，需回表补齐）
     */
    record VectorHit(String id, double score, VectorEntry entry) {
    }
}
