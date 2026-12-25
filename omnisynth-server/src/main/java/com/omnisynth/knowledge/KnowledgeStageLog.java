package com.omnisynth.knowledge;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/**
 * 文档解析阶段时间线（T-KB-15）。
 *
 * <p>把「受理 → 解析 → 切分 → 向量化 → 完成」各阶段的起止时间、耗时与失败原因
 * 序列化写入 {@code os_knowledge_doc.stage_log_json}，同时刷新 {@code last_stage_at}
 * 作为「疑似卡住」判定依据。</p>
 *
 * <p>条目状态取值：{@code running}（进行中）/ {@code done}（已完成）/ {@code failed}（失败）。
 * 读取历史文档（无时间线）时返回空列表，前端展示为「无阶段明细」。</p>
 */
@Component
public class KnowledgeStageLog {

    private static final Logger log = LoggerFactory.getLogger(KnowledgeStageLog.class);

    public static final String STAGE_ACCEPT = "受理";
    public static final String STAGE_PARSE = "解析";
    public static final String STAGE_SPLIT = "切分";
    public static final String STAGE_EMBED = "向量化";
    public static final String STAGE_DONE = "完成";
    public static final String STAGE_STOP = "停止";

    public static final String STATUS_RUNNING = "running";
    public static final String STATUS_DONE = "done";
    public static final String STATUS_FAILED = "failed";

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    private final KnowledgeDocRepository docRepository;
    private final ObjectMapper objectMapper;

    public KnowledgeStageLog(KnowledgeDocRepository docRepository, ObjectMapper objectMapper) {
        this.docRepository = docRepository;
        this.objectMapper = objectMapper;
    }

    /** 解析时间线 JSON 为条目列表；为空或格式异常时返回空列表 */
    public List<KnowledgeDtos.StageEntry> read(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        try {
            List<KnowledgeDtos.StageEntry> entries = objectMapper.readValue(json,
                    objectMapper.getTypeFactory().constructCollectionType(List.class,
                            KnowledgeDtos.StageEntry.class));
            return entries == null ? List.of() : entries;
        } catch (Exception e) {
            log.warn("解析阶段时间线 JSON 解析失败，按无明细处理：{}", e.getMessage());
            return List.of();
        }
    }

    /** 文档当前时间线条目（只读） */
    public List<KnowledgeDtos.StageEntry> entriesOf(KnowledgeDocEntity doc) {
        return doc == null ? List.of() : read(doc.getStageLogJson());
    }

    /** 重置时间线（重试 / 重建索引 / 停止解析后重新开始时使用） */
    @Transactional
    public void reset(String docId, List<KnowledgeDtos.StageEntry> entries) {
        docRepository.findById(docId).ifPresent(doc -> {
            LocalDateTime now = LocalDateTime.now();
            doc.setStageLogJson(write(entries == null ? List.of() : entries));
            doc.setLastStageAt(now);
            docRepository.save(doc);
        });
    }

    /** 追加一条已完成阶段 */
    @Transactional
    public void append(String docId, String stage, long costMs, String message) {
        docRepository.findById(docId).ifPresent(doc -> {
            LocalDateTime now = LocalDateTime.now();
            List<KnowledgeDtos.StageEntry> entries = new ArrayList<>(read(doc.getStageLogJson()));
            entries.add(new KnowledgeDtos.StageEntry(stage, STATUS_DONE,
                    TIME_FMT.format(now.minusNanos(costMs * 1_000_000L)),
                    TIME_FMT.format(now), Math.max(0, costMs), message));
            save(doc, entries, now);
        });
    }

    /** 阶段开始：追加一条进行中条目 */
    @Transactional
    public void start(String docId, String stage) {
        docRepository.findById(docId).ifPresent(doc -> {
            LocalDateTime now = LocalDateTime.now();
            List<KnowledgeDtos.StageEntry> entries = new ArrayList<>(read(doc.getStageLogJson()));
            entries.add(new KnowledgeDtos.StageEntry(stage, STATUS_RUNNING,
                    TIME_FMT.format(now), null, 0, null));
            save(doc, entries, now);
        });
    }

    /** 阶段完成：把最近一条进行中的同名条目收敛为已完成 */
    @Transactional
    public void finish(String docId, String stage, long costMs, String message) {
        docRepository.findById(docId).ifPresent(doc -> {
            LocalDateTime now = LocalDateTime.now();
            List<KnowledgeDtos.StageEntry> entries = new ArrayList<>(read(doc.getStageLogJson()));
            boolean replaced = false;
            for (int i = entries.size() - 1; i >= 0; i--) {
                KnowledgeDtos.StageEntry entry = entries.get(i);
                if (stage.equals(entry.stage()) && STATUS_RUNNING.equals(entry.status())) {
                    entries.set(i, new KnowledgeDtos.StageEntry(stage, STATUS_DONE,
                            entry.startedAt(), TIME_FMT.format(now), Math.max(0, costMs), message));
                    replaced = true;
                    break;
                }
            }
            if (!replaced) {
                entries.add(new KnowledgeDtos.StageEntry(stage, STATUS_DONE,
                        TIME_FMT.format(now.minusNanos(costMs * 1_000_000L)),
                        TIME_FMT.format(now), Math.max(0, costMs), message));
            }
            save(doc, entries, now);
        });
    }

    /** 阶段失败：把最近一条进行中的条目置为失败并写入原因；没有进行中条目时补一条「执行」失败 */
    @Transactional
    public void fail(String docId, String message) {
        docRepository.findById(docId).ifPresent(doc -> {
            LocalDateTime now = LocalDateTime.now();
            List<KnowledgeDtos.StageEntry> entries = new ArrayList<>(read(doc.getStageLogJson()));
            boolean marked = false;
            for (int i = entries.size() - 1; i >= 0; i--) {
                KnowledgeDtos.StageEntry entry = entries.get(i);
                if (STATUS_RUNNING.equals(entry.status())) {
                    long cost = elapsedMs(entry.startedAt(), now);
                    entries.set(i, new KnowledgeDtos.StageEntry(entry.stage(), STATUS_FAILED,
                            entry.startedAt(), TIME_FMT.format(now), cost, truncate(message, 280)));
                    marked = true;
                    break;
                }
            }
            if (!marked) {
                entries.add(new KnowledgeDtos.StageEntry("执行", STATUS_FAILED,
                        TIME_FMT.format(now), TIME_FMT.format(now), 0, truncate(message, 280)));
            }
            save(doc, entries, now);
        });
    }

    /** 手动停止：把进行中条目收敛为失败，并追加一条「停止」记录 */
    @Transactional
    public void stop(String docId, String message) {
        docRepository.findById(docId).ifPresent(doc -> {
            LocalDateTime now = LocalDateTime.now();
            List<KnowledgeDtos.StageEntry> entries = new ArrayList<>(read(doc.getStageLogJson()));
            for (int i = 0; i < entries.size(); i++) {
                KnowledgeDtos.StageEntry entry = entries.get(i);
                if (STATUS_RUNNING.equals(entry.status())) {
                    long cost = elapsedMs(entry.startedAt(), now);
                    entries.set(i, new KnowledgeDtos.StageEntry(entry.stage(), STATUS_FAILED,
                            entry.startedAt(), TIME_FMT.format(now), cost, truncate(message, 280)));
                }
            }
            entries.add(new KnowledgeDtos.StageEntry(STAGE_STOP, STATUS_DONE,
                    TIME_FMT.format(now), TIME_FMT.format(now), 0, truncate(message, 280)));
            save(doc, entries, now);
        });
    }

    private void save(KnowledgeDocEntity doc, List<KnowledgeDtos.StageEntry> entries, LocalDateTime now) {
        doc.setStageLogJson(write(entries));
        doc.setLastStageAt(now);
        docRepository.save(doc);
    }

    private String write(List<KnowledgeDtos.StageEntry> entries) {
        try {
            return objectMapper.writeValueAsString(entries);
        } catch (Exception e) {
            log.warn("阶段时间线序列化失败：{}", e.getMessage());
            return null;
        }
    }

    private long elapsedMs(String startedAt, LocalDateTime now) {
        if (startedAt == null || startedAt.isBlank()) {
            return 0;
        }
        try {
            LocalDateTime start = LocalDateTime.parse(startedAt, TIME_FMT);
            return Math.max(0, Duration.between(start, now).toMillis());
        } catch (Exception e) {
            return 0;
        }
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }
}
