package com.databuff.apm.ingest.config;

import com.databuff.apm.ingest.log.LogLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** 日志接收级别配置：OTLP 与 SkyWalking 的转换入口共用同一个阈值。 */
@Configuration
public class LogIngestConfiguration {

    private static final Logger log = LoggerFactory.getLogger(LogIngestConfiguration.class);

    @Bean
    LogLevel logMinLevel(@Value("${ingest.log.min-level:INFO}") String value) {
        LogLevel level = LogLevel.parse(value, LogLevel.INFO);
        if (value == null || !level.name().equalsIgnoreCase(value.trim())) {
            log.warn("Invalid ingest.log.min-level='{}', fallback to {}", value, level);
        }
        log.info("Log ingest min level: {} (lower-severity logs are discarded at convert stage)", level);
        return level;
    }
}
