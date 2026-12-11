package com.databuff.apm.web.tools.local;

import com.databuff.apm.web.config.WechatWorkProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Digital-expert tools that send messages to WeChat Work (企业微信) through the internal
 * ule-msg service. Messages are delivered by the 【AMP消息中心】 application; see the
 * "企业微信消息服务" wiki for the underlying HTTP contract.
 *
 * <p>All methods return a JSON string so the result stays consistent across the AgentScope
 * runtime and the standard MCP executor. No credentials are stored here: the service uses
 * {@code msgSource} to identify the caller, which is configurable per deployment.
 */
@Component
@Lazy
public class WechatWorkTools {

    private final WechatWorkProperties properties;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public WechatWorkTools(WechatWorkProperties properties, ObjectMapper objectMapper) {
        this.properties = properties;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(properties.connectTimeoutMs()))
                .build();
    }

    @Tool(converter = PlainTextToolResultConverter.class, description = """
            Send a message to WeChat Work (企业微信) users or departments through the internal message service.
            Messages are sent from the 【AMP消息中心】 application. At least one of toUser or toPart must be provided.
            msgType: text (default, supports <a> links and \\n line breaks, max 2048 bytes),
            textcard (requires title and url, max 512 bytes, supports <div>), markdown (partial syntax).
            Do NOT pass content as a JSON string. Keep content short; HTML tag support is limited.
            """)
    public String sendWechatWorkMessage(
            @ToolParam(name = "content", description = "Message body (plain text, may contain <a> links and \\n line breaks; not a JSON string)")
            String content,
            @ToolParam(name = "toUser", required = false, description = "WeChat Work accounts separated by |, e.g. user1|user2; use the part before @. Cannot both be empty with toPart")
            String toUser,
            @ToolParam(name = "toPart", required = false, description = "Department to broadcast to; cannot both be empty with toUser")
            String toPart,
            @ToolParam(name = "msgType", required = false, description = "Message type: text (default), textcard, markdown")
            String msgType,
            @ToolParam(name = "title", required = false, description = "Required when msgType=textcard: card title")
            String title,
            @ToolParam(name = "url", required = false, description = "Required when msgType=textcard: card jump URL")
            String url,
            @ToolParam(name = "agentId", required = false, description = "Optional: 1000043 = test message center; omit for default APM message center")
            Integer agentId,
            @ToolParam(name = "msgSource", required = false, description = "Optional override of message source, format module/appName, e.g. pub/ule-msg-war")
            String msgSource) {

        if (isBlank(content)) {
            return error("content is required");
        }
        if (isBlank(toUser) && isBlank(toPart)) {
            return error("at least one of toUser or toPart is required");
        }
        String type = normalizeMsgType(msgType);
        if ("textcard".equals(type) && (isBlank(title) || isBlank(url))) {
            return error("title and url are required when msgType=textcard");
        }

        Map<String, Object> payload = basePayload(msgSource, content, type);
        putIfPresent(payload, "toUser", toUser);
        putIfPresent(payload, "toPart", toPart);
        putIfPresent(payload, "title", title);
        putIfPresent(payload, "url", url);
        if (agentId != null) {
            payload.put("agentId", agentId);
        }
        return postJson(PATH_SEND_MESSAGE, payload);
    }

    @Tool(converter = PlainTextToolResultConverter.class, description = """
            Send a WeChat Work (企业微信) message to specified people by mobile number.
            The mobile must be registered in WeChat Work; use queryWechatWorkUserIdByMobile first if unsure.
            Multiple mobiles are separated by |. msgType supports text / textcard (textcard requires title and url).
            """)
    public String sendWechatWorkMessageByMobile(
            @ToolParam(name = "content", description = "Message content, may contain URL and line breaks; not a JSON string")
            String content,
            @ToolParam(name = "toUserMobile", required = false, description = "WeChat Work registered mobile(s), separated by |")
            String toUserMobile,
            @ToolParam(name = "msgType", required = false, description = "Message type: text (default), textcard")
            String msgType,
            @ToolParam(name = "title", required = false, description = "Required when msgType=textcard: card title")
            String title,
            @ToolParam(name = "url", required = false, description = "Required when msgType=textcard: card jump URL")
            String url,
            @ToolParam(name = "agentId", required = false, description = "Optional: 1000043 = test message center; omit for default APM message center")
            Integer agentId,
            @ToolParam(name = "msgSource", required = false, description = "Optional override of message source, format module/appName")
            String msgSource) {

        if (isBlank(content)) {
            return error("content is required");
        }
        if (isBlank(toUserMobile)) {
            return error("toUserMobile is required");
        }
        String type = normalizeMsgType(msgType);
        if ("textcard".equals(type) && (isBlank(title) || isBlank(url))) {
            return error("title and url are required when msgType=textcard");
        }

        Map<String, Object> payload = basePayload(msgSource, content, type);
        payload.put("toUserMobile", toUserMobile.trim());
        putIfPresent(payload, "title", title);
        putIfPresent(payload, "url", url);
        if (agentId != null) {
            payload.put("agentId", agentId);
        }
        return postJson(PATH_SEND_BY_MOBILE, payload);
    }

    @Tool(converter = PlainTextToolResultConverter.class, description = """
            Look up a WeChat Work userId by mobile number. Use this to confirm a mobile is registered
            in WeChat Work, or to obtain toUser before calling sendWechatWorkMessage.
            The returned data field is the user ID.
            """)
    public String queryWechatWorkUserIdByMobile(
            @ToolParam(name = "mobile", description = "Mobile number registered in WeChat Work")
            String mobile) {
        if (isBlank(mobile)) {
            return error("mobile is required");
        }
        String encoded = java.net.URLEncoder.encode(mobile.trim(), StandardCharsets.UTF_8);
        return get(PATH_QUERY_USER_ID + encoded);
    }

    @Tool(converter = PlainTextToolResultConverter.class, description = """
            Send a message to a WeChat Work group through a group robot webhook.
            webhookKey is the robot key (required). msgType supports text (default), textcard, markdown.
            For text messages, mentionedList (WeChat Work accounts) or mentionedMobileList (mobiles) can @ people;
            use "@all" to mention everyone. content is the message body; markdown supports partial syntax.
            """)
    public String sendWechatWorkBotMessage(
            @ToolParam(name = "content", description = "Message body; text/markdown plain text, textcard supports <div>")
            String content,
            @ToolParam(name = "webhookKey", description = "Group robot webhook key (required)")
            String webhookKey,
            @ToolParam(name = "msgType", required = false, description = "Message type: text (default), textcard, markdown")
            String msgType,
            @ToolParam(name = "mentionedList", required = false, description = "Optional: WeChat Work accounts to @, use @all for everyone")
            List<String> mentionedList,
            @ToolParam(name = "mentionedMobileList", required = false, description = "Optional: mobile numbers to @")
            List<String> mentionedMobileList) {

        if (isBlank(content)) {
            return error("content is required");
        }
        if (isBlank(webhookKey)) {
            return error("webhookKey is required");
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("webhookKey", webhookKey.trim());
        payload.put("msgType", normalizeMsgType(msgType));
        payload.put("content", content);
        if (mentionedList != null && !mentionedList.isEmpty()) {
            payload.put("mentionedList", mentionedList);
        }
        if (mentionedMobileList != null && !mentionedMobileList.isEmpty()) {
            payload.put("mentionedMobileList", mentionedMobileList);
        }
        return postJson(PATH_BOT_SEND, payload);
    }

    private Map<String, Object> basePayload(String msgSource, String content, String msgType) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("msgSource", isBlank(msgSource) ? properties.msgSource() : msgSource.trim());
        payload.put("content", content);
        payload.put("msgType", msgType);
        return payload;
    }

    private String postJson(String path, Map<String, Object> payload) {
        if (!properties.enabled()) {
            return error("WeChat Work message service is disabled (apm.wechat.enabled=false)");
        }
        String url = properties.baseUrl() + path;
        String body;
        try {
            body = objectMapper.writeValueAsString(payload);
        } catch (Exception e) {
            return error("failed to serialize request: " + e.getMessage());
        }
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(properties.readTimeoutMs()))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return renderResponse(response.statusCode(), response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return error("request interrupted");
        } catch (Exception e) {
            return error("request failed: " + e);
        }
    }

    private String get(String path) {
        if (!properties.enabled()) {
            return error("WeChat Work message service is disabled (apm.wechat.enabled=false)");
        }
        String url = properties.baseUrl() + path;
        try {
            HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofMillis(properties.readTimeoutMs()))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(
                    request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            return renderResponse(response.statusCode(), response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return error("request interrupted");
        } catch (Exception e) {
            return error("request failed: " + e);
        }
    }

    private String renderResponse(int statusCode, String body) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", statusCode >= 200 && statusCode < 300);
        result.put("statusCode", statusCode);
        result.put("response", parseBody(body));
        return json(result);
    }

    private Object parseBody(String body) {
        if (body == null || body.isBlank()) {
            return "";
        }
        String trimmed = body.trim();
        try {
            return objectMapper.readValue(trimmed, Object.class);
        } catch (Exception ignored) {
            return trimmed;
        }
    }

    private static String normalizeMsgType(String msgType) {
        return isBlank(msgType) ? "text" : msgType.trim();
    }

    private static void putIfPresent(Map<String, Object> payload, String key, String value) {
        if (!isBlank(value)) {
            payload.put(key, value.trim());
        }
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private String error(String message) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", false);
        result.put("error", message);
        return json(result);
    }

    private String json(Object value) {
        try {
            return objectMapper.writeValueAsString(value);
        } catch (Exception e) {
            return "{\"success\":false,\"error\":\"failed to serialize result\"}";
        }
    }

    private static final String PATH_SEND_MESSAGE = "/weixin/sendMsg";
    private static final String PATH_SEND_BY_MOBILE = "/weixin/sendMsgToQywxByMobile";
    private static final String PATH_QUERY_USER_ID = "/weixin/getUserIdByMobile/";
    private static final String PATH_BOT_SEND = "/bot/send";
}
