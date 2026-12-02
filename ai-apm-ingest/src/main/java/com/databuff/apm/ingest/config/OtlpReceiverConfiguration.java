package com.databuff.apm.ingest.config;

import com.databuff.apm.common.storage.DorisBatchWriter;
import com.databuff.apm.ingest.gateway.PipelineGateway;
import com.databuff.apm.ingest.log.LogLevel;
import com.databuff.apm.ingest.log.OtlpLogDirectWriter;
import com.databuff.apm.ingest.metric.OtlpMetricDirectWriter;
import com.databuff.apm.ingest.meta.MetaServiceCollector;
import com.databuff.apm.ingest.metric.MetricWriteRouter;
import com.databuff.apm.ingest.otel.OtelConverter;
import com.databuff.apm.ingest.otel.OtlpIngestService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OtlpReceiverConfiguration {

    @Bean
    OtelConverter otelConverter(LogLevel logMinLevel) {
        return new OtelConverter(logMinLevel);
    }

    @Bean
    OtlpMetricDirectWriter otlpMetricDirectWriter(
            MetricWriteRouter metricWriteRouter,
            MetaServiceCollector metaServiceCollector) {
        return new OtlpMetricDirectWriter(metricWriteRouter, metaServiceCollector);
    }

    @Bean
    OtlpLogDirectWriter otlpLogDirectWriter(
            DorisBatchWriter logBatchWriter,
            MetaServiceCollector metaServiceCollector,
            @Value("${ingest.doris.log-body-max-length:1048576}") int logBodyMaxLength) {
        return new OtlpLogDirectWriter(logBatchWriter, metaServiceCollector, logBodyMaxLength);
    }

    @Bean
    OtlpIngestService otlpIngestService(
            OtelConverter converter,
            PipelineGateway gateway,
            OtlpMetricDirectWriter otlpMetricDirectWriter,
            OtlpLogDirectWriter otlpLogDirectWriter) {
        return new OtlpIngestService(converter, gateway, otlpMetricDirectWriter, otlpLogDirectWriter);
    }
}
