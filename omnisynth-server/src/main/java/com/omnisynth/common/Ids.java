package com.omnisynth.common;

import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * 业务主键生成器。
 *
 * <p>采用「前缀 + 时间戳 + 随机后缀」的可读主键：既能在日志中直接定位创建时间，
 * 又避免多实例部署时自增 ID 冲突。正式接入分布式环境后可替换为雪花算法。</p>
 */
public final class Ids {

    private static final SecureRandom RANDOM = new SecureRandom();
    private static final DateTimeFormatter TS = DateTimeFormatter.ofPattern("yyyyMMddHHmmssSSS");

    private Ids() {
    }

    public static String next(String prefix) {
        return prefix + "-" + LocalDateTime.now().format(TS) + "-" + (1000 + RANDOM.nextInt(9000));
    }
}
