package com.databuff.apm.ingest.nginx;

import com.databuff.apm.common.support.IngestDropTracker;
import com.databuff.apm.ingest.otel.OtlpIngestService;
import io.opentelemetry.proto.collector.logs.v1.ExportLogsServiceRequest;
import io.opentelemetry.proto.collector.metrics.v1.ExportMetricsServiceRequest;
import io.opentelemetry.proto.collector.trace.v1.ExportTraceServiceRequest;
import io.opentelemetry.proto.logs.v1.ResourceLogs;
import io.opentelemetry.proto.metrics.v1.ResourceMetrics;
import io.opentelemetry.proto.trace.v1.ResourceSpans;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Nginx log ingestion entry point. Converts each Kafka access-log line into OTLP protobuf
 * requests and feeds them through {@link OtlpIngestService} so nginx traffic reuses the exact
 * same {@code /v1/traces} + {@code /v1/metrics} + {@code /v1/logs} pipeline as the agent:
 * <ul>
 *   <li>trace request → {@code trace_dc_span} + trace-derived HTTP metrics ({@code metric_service_http})</li>
 *   <li>metric request → HTTP counters written directly to {@code metric_service_http}</li>
 *   <li>log request → {@code log_dc_record}</li>
 * </ul>
 *
 * <p>新增 {@link #ingestLogLinesWithResult(List)}：除了 accepted，还返回被跳过的行数（噪音/坏行）
 * 与全局丢失计数差值。Kafka 消费端只用后者（droppedRows）决定是否可以安全提交 offset；
 * 被跳过的行属预期过滤，重放也无法修复，不阻断提交。
 */
public final class NginxIngestService {

    private static final Logger log = LoggerFactory.getLogger(NginxIngestService.class);

    /** 单批 ingest 的结果。droppedRows 是全局丢失计数器在本批期间的增量。 */
    public record IngestResult(int accepted, int convertedLines, int skippedLines, long droppedRows) {
        /**
         * 本批是否可安全提交 offset。只看真正的丢弃（排队/落库阶段），不看 skippedLines：
         * 噪音过滤、缺字段、坏 JSON 这类行重放一百次还是会被跳过，用「不提交 offset」应对它们
         * 没有意义，只会让分区反复暂停、吞吐降到 1 批/秒，且 offset 一直积压。
         */
        public boolean clean() {
            return droppedRows == 0;
        }
    }

    private final NginxOtlpConverter converter;
    private final OtlpIngestService otlpIngestService;
    private final AtomicLong requestsIngested = new AtomicLong();

    public NginxIngestService(NginxOtlpConverter converter, OtlpIngestService otlpIngestService) {
        this.converter = converter;
        this.otlpIngestService = otlpIngestService;
    }

    /**
     * Convert one nginx log line (JSON string) into OTLP and ingest it.
     *
     * @return number of spans accepted (0 or 1)
     */
    public int ingestLogLine(String json) {
        NginxOtlpConverter.Converted converted = converter.convert(json);
        if (converted == null) {
            return 0;
        }
        List<ResourceSpans> allSpans = new ArrayList<>(converted.traceRequest().getResourceSpansList());
        List<ResourceMetrics> allMetrics = new ArrayList<>(converted.metricRequest().getResourceMetricsList());
        List<ResourceLogs> allLogs = new ArrayList<>(converted.logRequest().getResourceLogsList());
        int accepted = ingest(new NginxOtlpConverter.Converted(
                ExportTraceServiceRequest.newBuilder().addAllResourceSpans(allSpans).build(),
                ExportMetricsServiceRequest.newBuilder().addAllResourceMetrics(allMetrics).build(),
                ExportLogsServiceRequest.newBuilder().addAllResourceLogs(allLogs).build()));

        if (accepted > 0) {
            requestsIngested.incrementAndGet();
        }
        return accepted;
    }

    /**
     * Batch ingest multiple log lines (e.g. from a polled Kafka record batch). Converted trace
     * resource-spans, metric resource-metrics and log resource-logs are merged into single
     * requests for efficiency.
     *
     * @return total spans accepted
     */
    public int ingestLogLines(List<String> logLines) {
        return ingestLogLinesWithResult(logLines).accepted();
    }

    /** 与 {@link #ingestLogLines(List)} 相同，但带回丢数据信息供 Kafka 提交决策使用。 */
    public IngestResult ingestLogLinesWithResult(List<String> logLines) {
        if (logLines == null || logLines.isEmpty()) {
            return new IngestResult(0, 0, 0, 0L);
        }
        long droppedBefore = IngestDropTracker.instance().total();
        List<ResourceSpans> allSpans = new ArrayList<>();
        List<ResourceMetrics> allMetrics = new ArrayList<>();
        List<ResourceLogs> allLogs = new ArrayList<>();
        int convertedCount = 0;
        int skipped = 0;
        for (String line : logLines) {
            NginxOtlpConverter.Converted converted = converter.convert(line);
            if (converted == null) {
                skipped++;
                continue;
            }
            allSpans.addAll(converted.traceRequest().getResourceSpansList());
            allMetrics.addAll(converted.metricRequest().getResourceMetricsList());
            allLogs.addAll(converted.logRequest().getResourceLogsList());
            convertedCount++;
        }
        if (convertedCount == 0) {
            return new IngestResult(0, 0, skipped, IngestDropTracker.instance().total() - droppedBefore);
        }
        int accepted = ingest(new NginxOtlpConverter.Converted(
                ExportTraceServiceRequest.newBuilder().addAllResourceSpans(allSpans).build(),
                ExportMetricsServiceRequest.newBuilder().addAllResourceMetrics(allMetrics).build(),
                ExportLogsServiceRequest.newBuilder().addAllResourceLogs(allLogs).build()));
        if (accepted > 0) {
            requestsIngested.addAndGet(accepted);
        }
        long dropped = IngestDropTracker.instance().total() - droppedBefore;
        if (dropped > 0) {
            // 真正的丢失：队列满/落库失败等，值得 warn 并阻断 offset 提交。
            log.warn("nginx batch dropped rows: lines={} converted={} skipped={} accepted={} droppedRows={}",
                    logLines.size(), convertedCount, skipped, accepted, dropped);
        } else if (skipped > 0) {
            // 业务噪音过滤 / 坏行，属预期行为，重放无法修复；仅 debug 观测，不阻断提交。
            log.debug("nginx batch skipped lines (noise/malformed): lines={} converted={} skipped={} accepted={}",
                    logLines.size(), convertedCount, skipped, accepted);
        }
        return new IngestResult(accepted, convertedCount, skipped, dropped);
    }

    /** 当前 trace 队列占用率（0~1），Kafka 消费端据此做 pause/resume 背压。 */
    public double traceQueueUsage() {
        return otlpIngestService.traceQueueUsage();
    }

    public long requestsIngested() {
        return requestsIngested.get();
    }

    /**
     * Push the converted OTLP requests through the standard pipeline. Trace spans drive the trace
     * storage and trace-derived HTTP metrics; the metric request writes HTTP counters directly;
     * logs are written to the log store.
     */
    private int ingest(NginxOtlpConverter.Converted converted) {
        int traces = otlpIngestService.ingestTraces(converted.traceRequest());
        otlpIngestService.ingestMetrics(converted.metricRequest());
        otlpIngestService.ingestLogs(converted.logRequest());
        return traces;
    }
}
