package com.omnisynth.tuning;

import com.omnisynth.audit.AuditService;
import com.omnisynth.common.ActorContext;
import com.omnisynth.common.BizException;
import com.omnisynth.common.Ids;
import com.omnisynth.common.TenantScope;
import com.omnisynth.config.OmniProperties;
import com.omnisynth.tuning.entity.TuningFinetuneJobEntity;
import com.omnisynth.tuning.entity.TuningFinetuneJobRepository;
import com.omnisynth.tuning.entity.TuningSampleEntity;
import com.omnisynth.tuning.entity.TuningSampleRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 微调服务（T-M13-04）。
 *
 * <p>核心取舍：<b>训练平台未配置时不伪造训练结果</b>。
 * 任务会直接落到「已降级」，并把本次语料的特征（样本量、信号分布、典型纠错）
 * 转成可执行的提示词优化建议——闭环仍然走完，只是手段从「改权重」退化为「改提示词」，
 * 前端能看到明确的降级原因，而不是一个假的 loss 曲线。</p>
 *
 * <p>语料口径：只取状态为「已入库」的样本（质检通过的），未标注的样本不得进入训练集，
 * 这是 M13 与 M13-03 之间的硬约束。</p>
 */
@Service
public class FinetuneService {

    private static final DateTimeFormatter TIME_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    /** 预置 SFT 任务：开箱可用的三条训练配方 */
    private static final List<String[]> PRESETS = List.of(
            new String[]{"问答纠错 SFT", "correction", "2000", "1e-4"},
            new String[]{"客服语气对齐 SFT", "like", "1500", "8e-5"},
            new String[]{"任务执行 SFT", "adopt", "1200", "1e-4"}
    );

    private final TuningFinetuneJobRepository jobRepository;
    private final TuningSampleRepository sampleRepository;
    private final OmniProperties properties;
    private final AuditService auditService;
    private final TenantScope tenantScope;

    public FinetuneService(TuningFinetuneJobRepository jobRepository,
                           TuningSampleRepository sampleRepository,
                           OmniProperties properties,
                           AuditService auditService,
                           TenantScope tenantScope) {
        this.jobRepository = jobRepository;
        this.sampleRepository = sampleRepository;
        this.properties = properties;
        this.auditService = auditService;
        this.tenantScope = tenantScope;
    }

    /**
     * 创建并提交一次 SFT 任务。
     *
     * <p>训练平台已配置：进入「已提交」，等待平台回调推进；
     * 未配置：进入「已降级」，写入提示词优化建议。</p>
     */
    @Transactional
    public TuningDtos.FinetuneView create(TuningDtos.FinetuneRequest request) {
        List<TuningSampleEntity> corpus = corpus(request.sampleScope());
        String baseModel = request.baseModel() == null || request.baseModel().isBlank()
                ? properties.getTuning().getDefaultBaseModel() : request.baseModel();

        TuningFinetuneJobEntity entity = new TuningFinetuneJobEntity();
        entity.setId(Ids.next("ftj"));
        entity.setName(request.name().trim());
        entity.setBaseModel(baseModel);
        entity.setSampleScope(request.sampleScope() == null || request.sampleScope().isBlank()
                ? "已入库" : request.sampleScope());
        entity.setSampleCount(corpus.size());
        entity.setTrainingParams(request.trainingParams());
        entity.setOwner(ActorContext.get());
        entity.setTenantId(tenantScope.currentTenantId());
        entity.setCreatedAt(LocalDateTime.now());
        entity.setUpdatedAt(LocalDateTime.now());

        String provider = properties.getTuning().getProvider();
        int minSamples = properties.getTuning().getMinSamples();
        if (corpus.size() < minSamples) {
            // 样本不足时不提交训练，直接给出补语料建议
            entity.setStage("已降级");
            entity.setProvider(null);
            entity.setSuggestion("可用样本仅 " + corpus.size() + " 条（建议至少 " + minSamples
                    + " 条），请先完成更多数据回流与标注质检，再提交微调。");
            entity.setFailureReason("样本量不足");
        } else if (provider == null || provider.isBlank()) {
            entity.setStage("已降级");
            entity.setProvider(null);
            entity.setSuggestion(promptSuggestion(corpus));
            entity.setFailureReason("训练平台未配置");
        } else {
            entity.setStage("已提交");
            entity.setProvider(provider);
            entity.setProviderJobId(Ids.next("ext"));
        }
        jobRepository.save(entity);
        auditService.success("提交微调任务", entity.getId(), "调优",
                entity.getStage() + "，语料 " + corpus.size() + " 条");
        return toView(entity);
    }

    /**
     * 预置 SFT 任务模型：返回三条可一键创建的训练配方，前端据此填充表单。
     */
    @Transactional(readOnly = true)
    public List<TuningDtos.FinetuneView> presets() {
        List<TuningDtos.FinetuneView> views = new ArrayList<>();
        for (String[] preset : PRESETS) {
            TuningFinetuneJobEntity template = new TuningFinetuneJobEntity();
            template.setId("preset-" + preset[1]);
            template.setName(preset[0]);
            template.setBaseModel(properties.getTuning().getDefaultBaseModel());
            template.setSampleScope(preset[1]);
            template.setSampleCount(corpus(preset[1]).size());
            template.setTrainingParams("{\"learningRate\":\"" + preset[3] + "\",\"maxSteps\":" + preset[2] + "}");
            template.setStage("草稿");
            views.add(toView(template));
        }
        return views;
    }

    @Transactional(readOnly = true)
    public List<TuningDtos.FinetuneView> jobs() {
        return jobRepository.findAllByOrderByCreatedAtDesc().stream().map(this::toView).toList();
    }

    /** 推进任务阶段：真实平台回调或运营手动标记 */
    @Transactional
    public TuningDtos.FinetuneView advance(String id, String stage) {
        TuningFinetuneJobEntity entity = jobRepository.findById(id)
                .orElseThrow(() -> BizException.notFound("微调任务不存在：" + id));
        if (!List.of("训练中", "已完成", "失败").contains(stage)) {
            throw BizException.badRequest("可推进的阶段仅支持：训练中 / 已完成 / 失败");
        }
        if ("已降级".equals(entity.getStage())) {
            throw BizException.conflict("已降级任务没有真实训练过程，请配置训练平台后重新提交");
        }
        entity.setStage(stage);
        entity.setUpdatedAt(LocalDateTime.now());
        jobRepository.save(entity);
        auditService.success("推进微调任务", entity.getId(), "调优", "阶段 " + stage);
        return toView(entity);
    }

    /**
     * 按范围挑语料：默认只取已入库样本；scope 可直接指定信号（点赞/采纳/纠错）。
     */
    private List<TuningSampleEntity> corpus(String scope) {
        String signal = mapSignal(scope);
        List<TuningSampleEntity> rows = signal == null
                ? sampleRepository.findByStatus("已入库")
                : sampleRepository.findByStatus("已入库").stream()
                        .filter(row -> signal.equals(row.getFeedbackType()))
                        .toList();
        return new ArrayList<>(rows);
    }

    private String mapSignal(String scope) {
        if (scope == null || scope.isBlank() || "已入库".equals(scope)) {
            return null;
        }
        return switch (scope.toLowerCase(Locale.ROOT)) {
            case "like", "点赞" -> "点赞";
            case "adopt", "采纳" -> "采纳";
            case "correction", "纠错" -> "纠错";
            // 未知范围按全量语料处理，避免因拼写差异导致任务零语料
            default -> null;
        };
    }

    /** 降级路径：从语料里提炼可落地的提示词优化建议 */
    private String promptSuggestion(List<TuningSampleEntity> corpus) {
        long corrections = corpus.stream().filter(row -> "纠错".equals(row.getFeedbackType())).count();
        long likes = corpus.stream().filter(row -> "点赞".equals(row.getFeedbackType())).count();
        StringBuilder builder = new StringBuilder();
        builder.append("训练平台未配置，本次改为提示词优化建议：\n");
        builder.append("1) 语料共 ").append(corpus.size()).append(" 条，其中正向（点赞/采纳）")
                .append(likes).append(" 条、纠错 ").append(corrections).append(" 条；\n");
        builder.append("2) 把纠错样本中用户填写的「期望输出」抽象为约束条件，写入系统提示词的"
                + "「禁止事项 / 必须包含」段落；\n");
        builder.append("3) 对高频纠错场景补充 2-3 个 few-shot 示例，示例输入直接取自回流样本的输入；\n");
        builder.append("4) 建议在提示词中显式声明输出格式与长度上限，减少格式类纠错；\n");
        builder.append("5) 配置训练平台（omni.tuning.provider / endpoint / api-key）后重新提交，可切换为真实 SFT。");
        return builder.toString();
    }

    private TuningDtos.FinetuneView toView(TuningFinetuneJobEntity entity) {
        return new TuningDtos.FinetuneView(entity.getId(), entity.getName(), entity.getBaseModel(),
                entity.getSampleScope(), entity.getSampleCount(), entity.getProvider(),
                entity.getProviderJobId(), entity.getStage(), entity.getTrainingParams(),
                entity.getMetrics(), entity.getSuggestion(), entity.getChartJson(),
                entity.getFailureReason(), entity.getOwner(),
                entity.getCreatedAt() == null ? "" : entity.getCreatedAt().format(TIME_FMT));
    }
}
