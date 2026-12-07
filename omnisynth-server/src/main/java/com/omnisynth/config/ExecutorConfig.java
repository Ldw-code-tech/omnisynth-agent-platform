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
}
