package com.databuff.apm.web.ai.platform.runtime;

import com.databuff.apm.web.ai.platform.tool.AiToolDefinition;
import com.databuff.apm.web.prometheus.PrometheusTimeWindow;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Creates read-only AgentScope tools backed directly by a Prometheus HTTP API. */
@Component
public class PrometheusToolProvider {

    private static final int DEFAULT_TIMEOUT_SECONDS = 20;
    private static final int DEFAULT_MAX_RESPONSE_BYTES = 2_000_000;
    private static final int DEFAULT_MAX_RANGE_SECONDS = 7 * 24 * 60 * 60;
    private static final int DEFAULT_MAX_DATA_POINTS = 720;
    private static final int DEFAULT_HISTORICAL_CUTOFF_SECONDS = 6 * 24 * 60 * 60;
    private static final Pattern DURATION_PART = Pattern.compile("(\\d+(?:\\.\\d+)?)(ms|s|m|h|d|w|y)");
    private static final Pattern EPOCH_SECONDS = Pattern.compile("\\d{1,10}(\\.\\d+)?");
    private static final Pattern EPOCH_MILLIS = Pattern.compile("\\d{13}");
    private static final DateTimeFormatter WALL_CLOCK = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    @Autowired
    public PrometheusToolProvider(ObjectMapper objectMapper) {
        this(objectMapper, HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    }

    PrometheusToolProvider(ObjectMapper objectMapper, HttpClient httpClient) {
        this.objectMapper = objectMapper;
        this.httpClient = httpClient;
    }

    public PrometheusTools create(AiToolDefinition tool) {
        return new PrometheusTools(parseConfig(tool), objectMapper, httpClient);
    }

    /** Returns false for an unconfigured tool without attempting a network request. */
    public boolean isConfigured(AiToolDefinition tool) {
        if (tool == null) {
            return false;
        }
        String endpoint = tool.implementation() == null ? "" : tool.implementation().trim();
        if (tool.configJson() != null && !tool.configJson().isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(tool.configJson());
                if (root != null && root.hasNonNull("endpoint")) {
                    endpoint = root.get("endpoint").asText("").trim();
                }
            } catch (Exception ignored) {
                return false;
            }
        }
        return !endpoint.isBlank();
    }

    public Map<String, Object> probe(AiToolDefinition tool, JsonNode body) {
        PrometheusTools tools = create(tool);
        String query = body != null && body.hasNonNull("query") ? body.get("query").asText() : "up";
        String time = body != null && body.hasNonNull("time") ? body.get("time").asText() : null;
        String output = tools.prometheusQuery(query, time);
        return Map.of("toolId", tool.toolId(), "ok", true, "query", query, "output", output);
    }

    PrometheusConfig parseConfig(AiToolDefinition tool) {
        String endpoint = tool == null || tool.implementation() == null ? "" : tool.implementation().trim();
        Map<String, String> headers = new LinkedHashMap<>();
        int timeoutSeconds = DEFAULT_TIMEOUT_SECONDS;
        int maxResponseBytes = DEFAULT_MAX_RESPONSE_BYTES;
        String apiPrefix = "/api/v1";
        String historicalEndpoint = "";
        String historicalApiPrefix = "/api/v1";
        int maxRangeSeconds = DEFAULT_MAX_RANGE_SECONDS;
        int maxDataPoints = DEFAULT_MAX_DATA_POINTS;
        int historicalCutoffSeconds = DEFAULT_HISTORICAL_CUTOFF_SECONDS;
        if (tool != null && tool.configJson() != null && !tool.configJson().isBlank()) {
            try {
                JsonNode root = objectMapper.readTree(tool.configJson());
                if (root.hasNonNull("endpoint")) {
                    endpoint = root.get("endpoint").asText("").trim();
                }
                if (root.has("headers") && root.get("headers").isObject()) {
                    Map<String, String> parsed = objectMapper.convertValue(
                            root.get("headers"), new TypeReference<Map<String, String>>() {});
                    if (parsed != null) {
                        parsed.forEach((key, value) -> {
                            if (key != null && !key.isBlank() && value != null) {
                                headers.put(key.trim(), value);
                            }
                        });
                    }
                }
                timeoutSeconds = bounded(root.path("timeoutSeconds").asInt(DEFAULT_TIMEOUT_SECONDS), 1, 120);
                maxResponseBytes = bounded(
                        root.path("maxResponseBytes").asInt(DEFAULT_MAX_RESPONSE_BYTES), 1_024, 10_000_000);
                if (root.hasNonNull("apiPrefix")) {
                    apiPrefix = normalizePrefix(root.get("apiPrefix").asText("/api/v1"));
                }
                if (root.hasNonNull("historicalEndpoint")) {
                    historicalEndpoint = root.get("historicalEndpoint").asText("").trim();
                }
                if (root.hasNonNull("historicalApiPrefix")) {
                    historicalApiPrefix = normalizePrefix(root.get("historicalApiPrefix").asText("/api/v1"));
                }
                // 上限与 PrometheusProperties.maxRangeSeconds() 保持一致（90 天）。
                maxRangeSeconds = bounded(
                        root.path("maxRangeSeconds").asInt(DEFAULT_MAX_RANGE_SECONDS), 60, 90 * 24 * 60 * 60);
                maxDataPoints = bounded(
                        root.path("maxDataPoints").asInt(DEFAULT_MAX_DATA_POINTS), 60, 5_000);
                historicalCutoffSeconds = bounded(
                        root.path("historicalCutoffSeconds").asInt(DEFAULT_HISTORICAL_CUTOFF_SECONDS),
                        3_600, 30 * 24 * 60 * 60);
            } catch (Exception e) {
                throw new IllegalArgumentException("Invalid Prometheus configJson: " + e.getMessage(), e);
            }
        }
        endpoint = normalizeEndpoint(endpoint, "Prometheus endpoint");
        if (!historicalEndpoint.isBlank()) {
            historicalEndpoint = normalizeEndpoint(historicalEndpoint, "Prometheus historical endpoint");
        }
        return new PrometheusConfig(
                endpoint, Map.copyOf(headers), timeoutSeconds, maxResponseBytes,
                apiPrefix, historicalEndpoint, historicalApiPrefix, maxRangeSeconds, maxDataPoints,
                historicalCutoffSeconds);
    }

    private static String normalizeEndpoint(String raw, String label) {
        String endpoint = raw == null ? "" : raw.trim();
        while (endpoint.endsWith("/")) {
            endpoint = endpoint.substring(0, endpoint.length() - 1);
        }
        URI uri;
        try {
            uri = URI.create(endpoint);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid " + label, e);
        }
        if (!("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme()))
                || uri.getHost() == null) {
            throw new IllegalArgumentException(label + " must be an absolute HTTP(S) URL");
        }
        return endpoint;
    }

    private static String normalizePrefix(String raw) {
        String prefix = raw == null ? "" : raw.trim();
        if (prefix.isEmpty()) {
            return "";
        }
        return "/" + prefix.replaceAll("^/+|/+$", "");
    }

    private static int bounded(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    record PrometheusConfig(
            String endpoint,
            Map<String, String> headers,
            int timeoutSeconds,
            int maxResponseBytes,
            String apiPrefix,
            String historicalEndpoint,
            String historicalApiPrefix,
            int maxRangeSeconds,
            int maxDataPoints,
            int historicalCutoffSeconds) {}

    public static final class PrometheusTools {
        private final PrometheusConfig config;
        private final ObjectMapper objectMapper;
        private final HttpClient httpClient;

        PrometheusTools(PrometheusConfig config, ObjectMapper objectMapper, HttpClient httpClient) {
            this.config = config;
            this.objectMapper = objectMapper;
            this.httpClient = httpClient;
        }

        @Tool(name = "prometheus_query", description = "只读查询 Prometheus 即时指标。用户询问服务器、主机、虚拟机、容器、Kubernetes 节点或实例的 CPU、内存、磁盘、网络、负载、进程、可用性等当前状态，或明确要求执行 PromQL 时，优先调用此工具；不要凭模型记忆回答指标值。")
        public String prometheusQuery(
                @ToolParam(name = "query", description = "PromQL expression") String query,
                @ToolParam(name = "time", required = false,
                        description = "Optional evaluation time: epoch seconds, RFC3339, or yyyy-MM-dd HH:mm:ss; defaults to now") String time) {
            require(query, "query");
            Double timeSeconds = parseTimestamp(time, "time");
            Map<String, String> params = new LinkedHashMap<>();
            params.put("query", query);
            if (timeSeconds != null) {
                params.put("time", epochParam(timeSeconds));
            }
            return get("/query", params, timeSeconds == null ? null : Math.round(timeSeconds));
        }

        @Tool(name = "prometheus_query_range", description = "只读查询 Prometheus 指标趋势。用户询问服务器/实例指标在一段时间内的变化、峰值、平均值、P95/P99、异常时间点或趋势时，必须优先调用此工具；使用 query_range 而不是多次猜测即时值。")
        public String prometheusQueryRange(
                @ToolParam(name = "query", description = "PromQL expression") String query,
                @ToolParam(name = "start", description = "Start time: epoch seconds, RFC3339, or yyyy-MM-dd HH:mm:ss") String start,
                @ToolParam(name = "end", description = "End time: epoch seconds, RFC3339, or yyyy-MM-dd HH:mm:ss") String end,
                @ToolParam(name = "step", description = "Resolution such as 30s, 1m, 5m; must be greater than 0") String step) {
            require(query, "query");
            require(start, "start");
            require(end, "end");
            require(step, "step");
            Double startSeconds = parseTimestamp(start, "start");
            Double endSeconds = parseTimestamp(end, "end");
            double stepSeconds = parseStepSeconds(step);
            validateRange(startSeconds, endSeconds, stepSeconds);
            List<PrometheusTimeWindow.Window> windows = PrometheusTimeWindow.split(
                    Math.round(startSeconds), Math.round(endSeconds),
                    Instant.now().getEpochSecond() - config.historicalCutoffSeconds(),
                    !config.historicalEndpoint().isBlank());
            List<JsonNode> parts = new ArrayList<>();
            List<String> notes = new ArrayList<>();
            for (PrometheusTimeWindow.Window window : windows) {
                Map<String, List<String>> params = new LinkedHashMap<>();
                params.put("query", List.of(query));
                params.put("start", List.of(epochParam(window.start())));
                params.put("end", List.of(epochParam(window.end())));
                params.put("step", List.of(stepParam(stepSeconds)));
                try {
                    parts.add(request("/query_range", params, window.historical()));
                } catch (IllegalArgumentException | IllegalStateException e) {
                    // 历史源不可用时降级为实时段，避免整段查询失败。
                    if (window.historical() && windows.size() > 1) {
                        notes.add("historical source unavailable, realtime segment only: " + e.getMessage());
                        continue;
                    }
                    throw e;
                }
            }
            // 单段且无降级时直接回传原始响应，保留 Prometheus 的 stats 等扩展字段。
            if (parts.size() == 1 && notes.isEmpty()) {
                return write(parts.get(0));
            }
            return mergeMatrix(parts, notes);
        }

        @Tool(name = "prometheus_series", description = "只读查找 Prometheus 时间序列和标签。当无法确定服务器指标名称、实例、主机、集群、namespace 或可用标签，需要先发现可查询的 series 时调用此工具。")
        public String prometheusSeries(
                @ToolParam(name = "match", description = "One or more series selectors") List<String> match,
                @ToolParam(name = "start", required = false,
                        description = "Optional start time: epoch seconds, RFC3339, or yyyy-MM-dd HH:mm:ss") String start,
                @ToolParam(name = "end", required = false,
                        description = "Optional end time: epoch seconds, RFC3339, or yyyy-MM-dd HH:mm:ss") String end) {
            if (match == null || match.isEmpty()) {
                throw new IllegalArgumentException("match is required");
            }
            Double startSeconds = parseTimestamp(start, "start");
            Double endSeconds = parseTimestamp(end, "end");
            if (startSeconds != null && endSeconds != null) {
                if (endSeconds <= startSeconds) {
                    throw new IllegalArgumentException("end must be after start");
                }
                long rangeSeconds = Math.max(1, Math.round(endSeconds - startSeconds));
                if (rangeSeconds > config.maxRangeSeconds()) {
                    throw new IllegalArgumentException(
                            "time range " + rangeSeconds + "s exceeds maxRangeSeconds=" + config.maxRangeSeconds()
                                    + "; narrow the range");
                }
            }
            long cutoff = Instant.now().getEpochSecond() - config.historicalCutoffSeconds();
            boolean historicalAvailable = !config.historicalEndpoint().isBlank();
            Map<String, List<String>> baseParams = new LinkedHashMap<>();
            baseParams.put("match[]", match);
            if (startSeconds == null || endSeconds == null) {
                Long point = startSeconds != null ? Math.round(startSeconds)
                        : endSeconds != null ? Math.round(endSeconds) : null;
                boolean historical = point != null
                        && historicalAvailable
                        && PrometheusTimeWindow.isHistorical(point, cutoff);
                if (startSeconds != null) {
                    baseParams.put("start", List.of(epochParam(startSeconds)));
                }
                if (endSeconds != null) {
                    baseParams.put("end", List.of(epochParam(endSeconds)));
                }
                return write(request("/series", baseParams, historical));
            }
            List<PrometheusTimeWindow.Window> windows = PrometheusTimeWindow.split(
                    Math.round(startSeconds), Math.round(endSeconds), cutoff, historicalAvailable);
            List<JsonNode> parts = new ArrayList<>();
            List<String> notes = new ArrayList<>();
            for (PrometheusTimeWindow.Window window : windows) {
                Map<String, List<String>> params = new LinkedHashMap<>(baseParams);
                params.put("start", List.of(epochParam(window.start())));
                params.put("end", List.of(epochParam(window.end())));
                try {
                    parts.add(request("/series", params, window.historical()));
                } catch (IllegalArgumentException | IllegalStateException e) {
                    // 与 queryRange 保持一致：只有存在实时段兜底时才降级，
                    // 否则纯历史段故障必须抛错，避免静默返回空 data。
                    if (window.historical() && windows.size() > 1) {
                        notes.add("historical source unavailable, realtime segment only: " + e.getMessage());
                        continue;
                    }
                    throw e;
                }
            }
            // 单段且无降级时直接回传原始响应，保留扩展字段。
            if (parts.size() == 1 && notes.isEmpty()) {
                return write(parts.get(0));
            }
            return mergeSeries(parts, notes);
        }

        @Tool(name = "prometheus_metadata", description = "只读查询 Prometheus 指标元数据。当需要确认服务器指标的名称、类型、单位、帮助说明，或在生成 PromQL 前核对指标含义时调用此工具。")
        public String prometheusMetadata(
                @ToolParam(name = "metric", required = false, description = "Optional metric name") String metric,
                @ToolParam(name = "limit", required = false, description = "Optional result limit") Integer limit) {
            Map<String, String> params = new LinkedHashMap<>();
            optional(params, "metric", metric);
            if (limit != null) {
                params.put("limit", String.valueOf(Math.max(1, Math.min(10_000, limit))));
            }
            return get("/metadata", params, null);
        }

        private String get(String path, Map<String, String> params, Long referenceEpochSeconds) {
            Map<String, List<String>> multi = new LinkedHashMap<>();
            params.forEach((key, value) -> multi.put(key, List.of(value)));
            boolean historical = referenceEpochSeconds != null
                    && !config.historicalEndpoint().isBlank()
                    && PrometheusTimeWindow.isHistorical(
                            referenceEpochSeconds, Instant.now().getEpochSecond() - config.historicalCutoffSeconds());
            return write(request(path, multi, historical));
        }

        private JsonNode request(String path, Map<String, List<String>> params, boolean historical) {
            StringBuilder url = new StringBuilder(urlFor(path, historical));
            boolean first = true;
            for (Map.Entry<String, List<String>> entry : params.entrySet()) {
                for (String value : entry.getValue()) {
                    if (value == null) {
                        continue;
                    }
                    url.append(first ? '?' : '&');
                    first = false;
                    url.append(encode(entry.getKey())).append('=').append(encode(value));
                }
            }
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url.toString()))
                    .timeout(Duration.ofSeconds(config.timeoutSeconds()))
                    .header("Accept", "application/json")
                    .GET();
            config.headers().forEach(builder::header);
            try {
                HttpResponse<String> response = sendWithRetry(builder.build());
                String body = response.body() == null ? "" : response.body();
                if (body.getBytes(StandardCharsets.UTF_8).length > config.maxResponseBytes()) {
                    throw new IllegalStateException("Prometheus response exceeds maxResponseBytes");
                }
                if (response.statusCode() < 200 || response.statusCode() >= 300) {
                    String detail = statusDetail(body);
                    if (response.statusCode() == 400 || response.statusCode() == 422) {
                        throw new IllegalArgumentException(
                                "Prometheus rejected query parameters: " + detail);
                    }
                    throw new IllegalStateException("Prometheus HTTP " + response.statusCode() + ": " + detail);
                }
                JsonNode json = objectMapper.readTree(body);
                if (!"success".equals(json.path("status").asText())) {
                    throw new IllegalStateException("Prometheus query failed: " + body);
                }
                return json;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Prometheus request interrupted", e);
            } catch (Exception e) {
                if (e instanceof IllegalStateException || e instanceof IllegalArgumentException) {
                    throw (RuntimeException) e;
                }
                throw new IllegalStateException("Prometheus request failed: " + e.getMessage(), e);
            }
        }

        private String write(JsonNode node) {
            try {
                return objectMapper.writeValueAsString(node);
            } catch (Exception e) {
                throw new IllegalStateException("Failed to serialize Prometheus response", e);
            }
        }

        /** 合并历史段与实时段的 matrix 结果：同 label 合并、按时间戳排序，实时段覆盖边界重复点。 */
        private String mergeMatrix(List<JsonNode> parts, List<String> notes) {
            Map<String, JsonNode> metrics = new LinkedHashMap<>();
            Map<String, TreeMap<Double, JsonNode>> samples = new LinkedHashMap<>();
            for (JsonNode part : parts) {
                for (JsonNode item : part.path("data").path("result")) {
                    JsonNode metric = item.path("metric");
                    String key = canonicalMetric(metric);
                    metrics.putIfAbsent(key, metric);
                    TreeMap<Double, JsonNode> points =
                            samples.computeIfAbsent(key, ignored -> new TreeMap<>());
                    for (JsonNode value : item.path("values")) {
                        points.put(value.path(0).asDouble(), value);
                    }
                }
            }
            ObjectNode root = objectMapper.createObjectNode();
            root.put("status", "success");
            ObjectNode data = root.putObject("data");
            data.put("resultType", "matrix");
            ArrayNode result = data.putArray("result");
            samples.forEach((key, points) -> {
                ObjectNode item = result.addObject();
                item.set("metric", metrics.get(key));
                ArrayNode values = item.putArray("values");
                points.values().forEach(values::add);
            });
            appendNotes(root, notes, parts);
            return write(root);
        }

        /** 合并历史段与实时段的 series 结果：按 label 集合去重。 */
        private String mergeSeries(List<JsonNode> parts, List<String> notes) {
            Map<String, JsonNode> labels = new LinkedHashMap<>();
            for (JsonNode part : parts) {
                for (JsonNode item : part.path("data")) {
                    labels.putIfAbsent(canonicalMetric(item), item);
                }
            }
            ObjectNode root = objectMapper.createObjectNode();
            root.put("status", "success");
            ArrayNode data = root.putArray("data");
            labels.values().forEach(data::add);
            appendNotes(root, notes, parts);
            return write(root);
        }

        private void appendNotes(ObjectNode root, List<String> notes, List<JsonNode> parts) {
            ArrayNode warnings = objectMapper.createArrayNode();
            notes.forEach(warnings::add);
            ArrayNode infos = objectMapper.createArrayNode();
            for (JsonNode part : parts) {
                part.path("warnings").forEach(warnings::add);
                part.path("infos").forEach(infos::add);
            }
            if (!warnings.isEmpty()) {
                root.set("warnings", warnings);
            }
            if (!infos.isEmpty()) {
                root.set("infos", infos);
            }
        }

        /** 生成无歧义的 label 集合键：长度前缀避免值中的 '=' / ',' 造成不同集合碰撞。 */
        private String canonicalMetric(JsonNode metric) {
            if (metric == null || !metric.isObject()) {
                return "";
            }
            TreeMap<String, String> sorted = new TreeMap<>();
            metric.fields().forEachRemaining(entry -> sorted.put(entry.getKey(), entry.getValue().asText("")));
            StringBuilder key = new StringBuilder();
            sorted.forEach((name, value) -> key.append(name.length()).append(':').append(name)
                    .append(value.length()).append(':').append(value));
            return key.toString();
        }

        private HttpResponse<String> sendWithRetry(HttpRequest request) throws java.io.IOException, InterruptedException {
            try {
                return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            } catch (HttpTimeoutException first) {
                try {
                    return httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                } catch (HttpTimeoutException second) {
                    throw new IllegalStateException(
                            "Prometheus request timed out after " + config.timeoutSeconds()
                                    + "s (retried once); narrow the query time range or raise "
                                    + "APM_PROMETHEUS_READ_TIMEOUT_MS", second);
                }
            }
        }

        private String urlFor(String path, boolean historical) {
            String base = historical ? config.historicalEndpoint() : config.endpoint();
            String prefix = historical ? config.historicalApiPrefix() : config.apiPrefix();
            String normalizedPath = path.startsWith("/") ? path.substring(1) : path;
            if (!prefix.isEmpty() && base.endsWith(prefix)) {
                return base + "/" + normalizedPath;
            }
            return base + prefix + "/" + normalizedPath;
        }

        private void validateRange(double startSeconds, double endSeconds, double stepSeconds) {
            if (endSeconds <= startSeconds) {
                throw new IllegalArgumentException("end must be after start");
            }
            long rangeSeconds = Math.max(1, Math.round(endSeconds - startSeconds));
            if (rangeSeconds > config.maxRangeSeconds()) {
                throw new IllegalArgumentException(
                        "time range " + rangeSeconds + "s exceeds maxRangeSeconds=" + config.maxRangeSeconds()
                                + "; narrow the range or split it into smaller windows");
            }
            long points = (long) Math.floor(rangeSeconds / stepSeconds) + 1;
            if (points > config.maxDataPoints()) {
                long minStep = (long) Math.ceil(rangeSeconds / (double) Math.max(1, config.maxDataPoints() - 1));
                throw new IllegalArgumentException(
                        "too many data points: " + points + " > maxDataPoints=" + config.maxDataPoints()
                                + "; increase step to at least " + Math.max(1, minStep) + "s or narrow the range");
            }
        }

        private static Double parseTimestamp(String raw, String field) {
            if (raw == null || raw.isBlank()) {
                return null;
            }
            String value = raw.trim();
            Double seconds = null;
            if ("now".equalsIgnoreCase(value)) {
                seconds = (double) Instant.now().getEpochSecond();
            } else if (EPOCH_SECONDS.matcher(value).matches()) {
                seconds = Double.parseDouble(value);
            } else if (EPOCH_MILLIS.matcher(value).matches()) {
                seconds = Double.parseDouble(value) / 1_000d;
            } else {
                seconds = parseIsoTimestamp(value);
            }
            if (seconds == null || seconds <= 0) {
                throw new IllegalArgumentException(
                        field + " must be epoch seconds, RFC3339, yyyy-MM-dd HH:mm:ss, or yyyy-MM-dd; got: " + raw);
            }
            return seconds;
        }

        private static Double parseIsoTimestamp(String value) {
            try {
                return (double) Instant.parse(value).getEpochSecond();
            } catch (Exception ignored) {
                // try offset / local forms below
            }
            try {
                return (double) OffsetDateTime.parse(value).toEpochSecond();
            } catch (Exception ignored) {
                // try local wall-clock form below
            }
            try {
                return (double) LocalDateTime.parse(value, WALL_CLOCK)
                        .atZone(ZoneId.systemDefault()).toEpochSecond();
            } catch (Exception ignored) {
                // try date-only form below
            }
            try {
                return (double) LocalDate.parse(value)
                        .atStartOfDay(ZoneId.systemDefault()).toEpochSecond();
            } catch (Exception ignored) {
                return null;
            }
        }

        /** 解析为秒数（可为小数）仅用于点数校验；真正的 step 值原样透传给 Prometheus。 */
        private static double parseStepSeconds(String raw) {
            String value = raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
            if (value.matches("\\d+(?:\\.\\d+)?")) {
                double seconds = Double.parseDouble(value);
                if (seconds <= 0) {
                    throw new IllegalArgumentException("step must be greater than 0");
                }
                return seconds;
            }
            Matcher matcher = DURATION_PART.matcher(value);
            double totalSeconds = 0;
            int consumed = 0;
            while (matcher.find()) {
                if (matcher.start() != consumed) {
                    break;
                }
                double amount = Double.parseDouble(matcher.group(1));
                totalSeconds += amount * switch (matcher.group(2)) {
                    case "ms" -> 0.001d;
                    case "s" -> 1d;
                    case "m" -> 60d;
                    case "h" -> 3_600d;
                    case "d" -> 86_400d;
                    case "w" -> 604_800d;
                    case "y" -> 31_536_000d;
                    default -> 0d;
                };
                consumed = matcher.end();
            }
            if (consumed == 0 || consumed != value.length() || totalSeconds <= 0) {
                throw new IllegalArgumentException(
                        "step must be a positive duration such as 30s, 1m, or 5m; got: " + raw);
            }
            return totalSeconds;
        }

        private static String epochParam(double seconds) {
            if (seconds == Math.rint(seconds)) {
                return Long.toString((long) seconds);
            }
            return java.math.BigDecimal.valueOf(seconds).stripTrailingZeros().toPlainString();
        }

        /** 把解析出的秒数规范化为 Prometheus duration，保留亚秒精度且避免原样透传的大小写问题。 */
        private static String stepParam(double seconds) {
            if (seconds >= 1 && seconds == Math.rint(seconds)) {
                return (long) seconds + "s";
            }
            return java.math.BigDecimal.valueOf(seconds).stripTrailingZeros().toPlainString() + "s";
        }

        private static String statusDetail(String body) {
            if (body == null || body.isBlank()) {
                return "(empty response)";
            }
            return body.length() > 500 ? body.substring(0, 500) + "..." : body;
        }

        private static void require(String value, String name) {
            if (value == null || value.isBlank()) {
                throw new IllegalArgumentException(name + " is required");
            }
        }

        private static void optional(Map<String, String> params, String key, String value) {
            if (value != null && !value.isBlank()) {
                params.put(key, value.trim());
            }
        }

        private static String encode(String value) {
            return URLEncoder.encode(value, StandardCharsets.UTF_8);
        }
    }
}
