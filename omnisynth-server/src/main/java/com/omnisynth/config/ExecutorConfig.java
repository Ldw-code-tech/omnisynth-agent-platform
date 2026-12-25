package com.omnisynth.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * 运行引擎线程池配置。
 *
 * <p>工作流执行是长耗时任务，必须与 Web 请求线程隔离：
 * 请求线程只负责落库与返回执行 ID，节点调度在独立线程池中推进。
 * 队列满时采用 CallerRunsPolicy，宁可让提交方降速，也不静默丢弃任务。</p>
 */
@Configuration
public class ExecutorConfig {

    /** 执行引擎专用线程池，Bean 名称在引擎中显式引用 */
    @Bean("engineExecutor")
    public ThreadPoolTaskExecutor engineExecutor(OmniProperties properties) {
        OmniProperties.Engine engine = properties.getEngine();
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(engine.getExecutorCoreSize());
        executor.setMaxPoolSize(engine.getExecutorMaxSize());
        executor.setQueueCapacity(engine.getExecutorQueueCapacity());
        executor.setThreadNamePrefix("omni-engine-");
        executor.setRejectedExecutionHandler(new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());
        // 优雅停机：等待正在执行的节点完成，避免执行记录停在 RUNNING 状态
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        executor.initialize();
        return executor;
    }

    /**
     * 任务执行状态写入器（T-M2-04）。
     *
     * <p>任务执行线程本身不开长事务，每次节点状态变更由此写入器单独开事务落库，
     * 保证前端能即时看到进度，同时避免长事务占用连接池。</p>
     */
    @Bean
    public com.omnisynth.planner.TaskExecutionState taskExecutionState(
            com.omnisynth.planner.TaskStore taskStore,
            com.omnisynth.engine.ExecutionRepository executionRepository,
            com.omnisynth.planner.TaskEventPublisher eventPublisher,
            com.omnisynth.engine.HitlTaskRepository hitlTaskRepository,
            com.omnisynth.developer.DeveloperService developerService,
            com.omnisynth.engine.OtelExporter otelExporter) {
        return com.omnisynth.planner.TaskExecutionState.of(
                taskStore, executionRepository, eventPublisher, hitlTaskRepository, developerService, otelExporter);
    }

    /**
     * Step 级 trace 采集器（T-M10-02）。
     *
     * <p>采集点由执行器显式调用，不依赖 AOP：只有执行线程知道
     * 「这次调用属于哪个任务的哪一步」，方法签名里拿不到该上下文。</p>
     */
    @Bean
    public com.omnisynth.engine.TraceCollector traceCollector(com.fasterxml.jackson.databind.ObjectMapper objectMapper,
                                                              com.omnisynth.engine.OtelExporter otelExporter) {
        return new com.omnisynth.engine.TraceCollector(objectMapper, otelExporter);
    }

    /**
     * 知识入库专用线程池（P2-B 增强）。
     *
     * <p>文档切分与向量化可能包含网络调用，必须与 HTTP 线程、
     * 工作流执行线程隔离：上传接口只投递任务，不等待处理完成。
     * 线程数保持较小规模，避免大量文档同时向量化挤占下游模型配额。</p>
     */
    @Bean("knowledgeExecutor")
    public ThreadPoolTaskExecutor knowledgeExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(2);
        executor.setMaxPoolSize(4);
        executor.setQueueCapacity(200);
        executor.setThreadNamePrefix("omni-kb-");
        // T-KB-09：任务已持久化到 os_knowledge_task，队列满时直接拒绝，
        // 由派发器把任务退回「待执行」等待下一轮，避免 CallerRunsPolicy 占用调用线程
        executor.setRejectedExecutionHandler(new java.util.concurrent.ThreadPoolExecutor.AbortPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        executor.initialize();
        return executor;
    }

    /**
     * 会话流式回复线程池。
     *
     * <p>大模型调用耗时较长，放到独立线程池执行，SSE 连接不占用 Web 请求线程；
     * 线程数与队列保持克制，避免下游模型配额被瞬时打满。</p>
     */
    @Bean("chatExecutor")
    public ThreadPoolTaskExecutor chatExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(4);
        executor.setMaxPoolSize(16);
        executor.setQueueCapacity(100);
        executor.setThreadNamePrefix("omni-chat-");
        executor.setRejectedExecutionHandler(new java.util.concurrent.ThreadPoolExecutor.CallerRunsPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(20);
        executor.initialize();
        return executor;
    }
}
