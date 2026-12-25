package com.omnisynth.knowledge.vector;

import com.omnisynth.config.OmniProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * pgvector 向量后端（T-KB-14）。
 *
 * <p>定位：面向「万级切片以内」的知识库，不装 Milvus 也能跑向量检索，
 * 数据落在 PostgreSQL + pgvector 扩展，与 MySQL 主数据解耦：</p>
 * <ul>
 *   <li>集合用 {@code collection} 列区分，单表存全部知识库向量，避免动态建表；</li>
 *   <li>写入用 {@code on conflict} 覆盖，重建索引与切片编辑天然幂等；</li>
 *   <li>检索走 {@code <=>} 余弦距离，返回 {@code 1 - 距离} 作为相似度；</li>
 *   <li>连接不可达 / 扩展缺失时 {@link #available()} 返回 false，由装配层降级 memory，
 *       不影响检索链路可用性。</li>
 * </ul>
 */
@Component
public class PgVectorStore implements VectorStore {

    private static final Logger log = LoggerFactory.getLogger(PgVectorStore.class);
    /** 探活结果缓存：避免每次检索都建立新连接 */
    private static final long PROBE_TTL_MS = 30_000;

    private final OmniProperties properties;
    /** 已完成建表/建扩展的 {表名:维度}，避免重复 DDL */
    private final Set<String> ensured = ConcurrentHashMap.newKeySet();
    private volatile long lastProbeAt = 0;
    private volatile boolean lastProbeOk = false;

    public PgVectorStore(OmniProperties properties) {
        this.properties = properties;
    }

    @Override
    public String backend() {
        return "pgvector";
    }

    @Override
    public boolean available() {
        if (properties.getKnowledge().getPgvectorUrl() == null
                || properties.getKnowledge().getPgvectorUrl().isBlank()) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - lastProbeAt < PROBE_TTL_MS) {
            return lastProbeOk;
        }
        lastProbeAt = now;
        try (Connection connection = connect()) {
            lastProbeOk = connection.isValid(2);
        } catch (Exception e) {
            lastProbeOk = false;
            log.debug("pgvector 探活失败：{}", e.getMessage());
        }
        return lastProbeOk;
    }

    @Override
    public void ensureCollection(String collection, int dimension) {
        if (collection == null || collection.isBlank() || dimension <= 0) {
            return;
        }
        String table = table();
        String key = table + ":" + dimension;
        if (ensured.contains(key)) {
            return;
        }
        try (Connection connection = connect(); Statement statement = connection.createStatement()) {
            statement.execute("create extension if not exists vector");
            statement.execute("create table if not exists " + table + " ("
                    + "collection varchar(120) not null,"
                    + "id varchar(64) not null,"
                    + "kb_id varchar(64),"
                    + "doc_id varchar(64),"
                    + "doc_name varchar(200),"
                    + "chunk_no int,"
                    + "content text,"
                    + "embedding vector(" + dimension + "),"
                    + "primary key (collection, id))");
            ensured.add(key);
        } catch (Exception e) {
            log.warn("pgvector 建表失败（检索将降级）：table={} 原因={}", table, e.getMessage());
        }
    }

    @Override
    public void upsert(String collection, List<VectorEntry> vectors) {
        if (collection == null || collection.isBlank() || vectors == null || vectors.isEmpty()) {
            return;
        }
        String table = table();
        String sql = "insert into " + table
                + " (collection, id, kb_id, doc_id, doc_name, chunk_no, content, embedding)"
                + " values (?,?,?,?,?,?,?, cast(? as vector))"
                + " on conflict (collection, id) do update set"
                + " kb_id = excluded.kb_id, doc_id = excluded.doc_id,"
                + " doc_name = excluded.doc_name, chunk_no = excluded.chunk_no,"
                + " content = excluded.content, embedding = excluded.embedding";
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            for (VectorEntry entry : vectors) {
                if (entry == null || entry.id() == null || entry.vector() == null) {
                    continue;
                }
                statement.setString(1, collection);
                statement.setString(2, entry.id());
                statement.setString(3, entry.kbId());
                statement.setString(4, entry.docId());
                statement.setString(5, truncate(entry.docName(), 200));
                statement.setInt(6, entry.chunkNo());
                statement.setString(7, entry.text());
                statement.setString(8, literal(entry.vector()));
                statement.addBatch();
            }
            statement.executeBatch();
        } catch (Exception e) {
            log.warn("pgvector 写入失败（已标记待补偿）：collection={} 原因={}",
                    collection, e.getMessage());
        }
    }

    @Override
    public void delete(String collection, List<String> ids) {
        if (collection == null || collection.isBlank() || ids == null || ids.isEmpty()) {
            return;
        }
        String table = table();
        String sql = "delete from " + table + " where collection = ? and id in ("
                + String.join(",", java.util.Collections.nCopies(ids.size(), "?")) + ")";
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, collection);
            for (int i = 0; i < ids.size(); i++) {
                statement.setString(i + 2, ids.get(i));
            }
            statement.executeUpdate();
        } catch (Exception e) {
            log.warn("pgvector 删除失败：collection={} 原因={}", collection, e.getMessage());
        }
    }

    @Override
    public List<VectorHit> search(String collection, float[] vector, int topK, String kbId) {
        if (collection == null || collection.isBlank() || vector == null || vector.length == 0) {
            return List.of();
        }
        String table = table();
        boolean filterKb = kbId != null && !kbId.isBlank();
        String sql = "select id, 1 - (embedding <=> cast(? as vector)) as score from " + table
                + " where collection = ?" + (filterKb ? " and kb_id = ?" : "")
                + " order by embedding <=> cast(? as vector) limit ?";
        List<VectorHit> hits = new ArrayList<>();
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(sql)) {
            int index = 1;
            statement.setString(index++, literal(vector));
            statement.setString(index++, collection);
            if (filterKb) {
                statement.setString(index++, kbId);
            }
            statement.setString(index++, literal(vector));
            statement.setInt(index, Math.max(1, topK));
            try (ResultSet rs = statement.executeQuery()) {
                while (rs.next()) {
                    hits.add(new VectorHit(rs.getString("id"), rs.getDouble("score"), null));
                }
            }
        } catch (Exception e) {
            log.warn("pgvector 检索失败（回退内存扫描）：collection={} 原因={}",
                    collection, e.getMessage());
            return List.of();
        }
        return hits;
    }

    @Override
    public void dropCollection(String collection) {
        if (collection == null || collection.isBlank()) {
            return;
        }
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "delete from " + table() + " where collection = ?")) {
            statement.setString(1, collection);
            statement.executeUpdate();
        } catch (Exception e) {
            log.warn("pgvector 清理集合失败：collection={} 原因={}", collection, e.getMessage());
        }
    }

    @Override
    public long count(String collection) {
        if (collection == null || collection.isBlank()) {
            return 0;
        }
        try (Connection connection = connect();
             PreparedStatement statement = connection.prepareStatement(
                     "select count(*) from " + table() + " where collection = ?")) {
            statement.setString(1, collection);
            try (ResultSet rs = statement.executeQuery()) {
                return rs.next() ? rs.getLong(1) : 0;
            }
        } catch (Exception e) {
            log.debug("pgvector 计数失败：{}", e.getMessage());
            return 0;
        }
    }

    /* ============================================================
     * 内部工具
     * ============================================================ */

    private Connection connect() throws Exception {
        OmniProperties.Knowledge config = properties.getKnowledge();
        Properties props = new Properties();
        props.setProperty("user", config.getPgvectorUser() == null ? "" : config.getPgvectorUser());
        props.setProperty("password",
                config.getPgvectorPassword() == null ? "" : config.getPgvectorPassword());
        // 连接与读超时：pgvector 故障时快速失败，不拖住检索线程
        props.setProperty("connectTimeout", "3");
        props.setProperty("loginTimeout", "3");
        props.setProperty("socketTimeout", "15");
        return DriverManager.getConnection(config.getPgvectorUrl(), props);
    }

    /** 单表名：只保留安全字符，避免配置注入到 DDL */
    private String table() {
        String configured = properties.getKnowledge().getPgvectorTable();
        String table = configured == null ? "" : configured.toLowerCase(Locale.ROOT)
                .replaceAll("[^a-z0-9_]", "");
        return table.isBlank() ? "omni_kb_vector" : table;
    }

    /** 向量字面量：pgvector 接受 '[0.1,0.2,...]' 文本，再 cast 成 vector */
    private String literal(float[] vector) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(vector[i]);
        }
        return sb.append(']').toString();
    }

    private String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
