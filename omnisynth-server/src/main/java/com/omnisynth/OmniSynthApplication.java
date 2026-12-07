package com.omnisynth;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 万象智合 OmniSynth 服务端启动类。
 *
 * <p>二期首批交付范围：P2-A 运行引擎（工作流 DAG 执行、HITL 挂起与恢复、执行事件推送）
 * 与 P2-G 广场补全（工作流广场、我的草稿、用量排行、订阅）。</p>
 */
@EnableAsync
@EnableScheduling
@SpringBootApplication
public class OmniSynthApplication {

    public static void main(String[] args) {
        SpringApplication.run(OmniSynthApplication.class, args);
    }
}
