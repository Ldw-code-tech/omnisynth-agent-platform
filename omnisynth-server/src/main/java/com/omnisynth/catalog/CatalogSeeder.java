package com.omnisynth.catalog;

import com.omnisynth.common.Ids;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;

/**
 * 组件中心与原子库种子数据。
 *
 * <p>仅在空库时写入，避免覆盖运营后续维护的真实数据。</p>
 */
@Component
public class CatalogSeeder implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CatalogSeeder.class);

    private final ComponentRepository componentRepository;
    private final AtomRepository atomRepository;

    public CatalogSeeder(ComponentRepository componentRepository, AtomRepository atomRepository) {
        this.componentRepository = componentRepository;
        this.atomRepository = atomRepository;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (componentRepository.count() == 0) {
            seedComponent("会议纪要生成组件", "内容生成", "v2.1", "将会议录音转写整理为结构化纪要，支持待办抽取",
                    "[\"ASR 转写\",\"要点抽取\"]", "已上架", 12840, 98.6);
            seedComponent("合同条款检索组件", "RAG", "v1.6", "基于知识库的合同条款混合检索与引用溯源",
                    "[\"混合检索\",\"重排\"]", "已上架", 8620, 97.9);
            seedComponent("敏感信息脱敏组件", "安全脱敏", "v1.3", "识别并脱敏身份证、手机号、银行卡等敏感字段",
                    "[\"正则规则\",\"NER\"]", "已上架", 15420, 99.2);
            seedComponent("高风险动作确认组件", "HITL", "v1.1", "在资金、对外发布等高风险节点插入人工确认",
                    "[\"审批流\"]", "已上架", 3260, 99.8);
            seedComponent("票据 OCR 组件", "多模态", "v0.9", "识别发票、行程单等票据结构化字段",
                    "[\"OCR\",\"字段抽取\"]", "待上架", 420, 96.5);
            seedComponent("全链路审计组件", "留痕审计", "v2.0", "记录输入输出、模型版本与调用凭证，支持回放",
                    "[\"审计日志\"]", "已上架", 21300, 99.9);
            log.info("组件中心种子数据已写入 6 条");
        }
        if (atomRepository.count() == 0) {
            seedAtom("企业知识问答", "知识问答", "RAG Engine", "v2.0", "检索企业知识库并生成带引用的回答", 26800, 860, 98.4);
            seedAtom("会议纪要生成", "内容生成", "LLM Router", "v1.8", "按模板生成会议纪要、决议与待办", 18400, 1240, 97.6);
            seedAtom("合规文本审核", "审核检测", "Guard Engine", "v1.5", "检测绝对化用语、敏感词与合规风险", 12600, 420, 99.1);
            seedAtom("经营数据分析", "数据分析", "SQL Agent", "v1.2", "把自然语言问题转换为分析结论与图表数据", 6800, 2100, 96.2);
            log.info("原子组件库种子数据已写入 4 条");
        }
    }

    private void seedComponent(String name, String category, String version, String description,
                               String dependencies, String status, long calls, double successRate) {
        ComponentEntity entity = new ComponentEntity();
        entity.setId(Ids.next("comp"));
        entity.setName(name);
        entity.setCategory(category);
        entity.setVersion(version);
        entity.setDescription(description);
        entity.setDependenciesJson(dependencies);
        entity.setStatus(status);
        entity.setCalls(calls);
        entity.setSuccessRate(successRate);
        entity.setUpdatedAt(LocalDateTime.now());
        componentRepository.save(entity);
    }

    private void seedAtom(String name, String category, String engine, String version,
                          String description, long calls, long p95, double successRate) {
        AtomEntity entity = new AtomEntity();
        entity.setId(Ids.next("atom"));
        entity.setName(name);
        entity.setCategory(category);
        entity.setEngine(engine);
        entity.setVersion(version);
        entity.setDescription(description);
        entity.setCalls(calls);
        entity.setP95(p95);
        entity.setSuccessRate(successRate);
        entity.setStatus("可用");
        entity.setUpdatedAt(LocalDateTime.now());
        atomRepository.save(entity);
    }
}
