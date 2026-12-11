package com.databuff.apm.web.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Application-file configuration for the internal 企业微信 (WeChat Work) message service.
 * The service sends messages through the 【AMP消息中心】 application; {@code msgSource} must
 * identify the calling module/application (format: {@code pub/ule-msg-war}).
 */
@ConfigurationProperties(prefix = "apm.wechat")
public class WechatWorkProperties {

    /** Default production service base path, matching the 企业微信消息服务 wiki. */
    private static final String DEFAULT_BASE_URL = "http://pub-ule-msg.http.prd.uledns.com/uleMsgWar";
    private static final String DEFAULT_MSG_SOURCE = "apm/ai-apm-web";
    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 3_000;
    private static final int DEFAULT_READ_TIMEOUT_MS = 10_000;

    private boolean enabled = true;
    private String baseUrl = DEFAULT_BASE_URL;
    private String msgSource = DEFAULT_MSG_SOURCE;
    private int connectTimeoutMs = DEFAULT_CONNECT_TIMEOUT_MS;
    private int readTimeoutMs = DEFAULT_READ_TIMEOUT_MS;

    public boolean enabled() {
        return enabled;
    }

    public String baseUrl() {
        return baseUrl == null || baseUrl.isBlank() ? DEFAULT_BASE_URL : baseUrl.trim();
    }

    public String msgSource() {
        return msgSource == null || msgSource.isBlank() ? DEFAULT_MSG_SOURCE : msgSource.trim();
    }

    public int connectTimeoutMs() {
        return connectTimeoutMs > 0 ? connectTimeoutMs : DEFAULT_CONNECT_TIMEOUT_MS;
    }

    public int readTimeoutMs() {
        return readTimeoutMs > 0 ? readTimeoutMs : DEFAULT_READ_TIMEOUT_MS;
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getBaseUrl() {
        return baseUrl;
    }

    public void setBaseUrl(String baseUrl) {
        this.baseUrl = baseUrl;
    }

    public String getMsgSource() {
        return msgSource;
    }

    public void setMsgSource(String msgSource) {
        this.msgSource = msgSource;
    }

    public int getConnectTimeoutMs() {
        return connectTimeoutMs;
    }

    public void setConnectTimeoutMs(int connectTimeoutMs) {
        this.connectTimeoutMs = connectTimeoutMs;
    }

    public int getReadTimeoutMs() {
        return readTimeoutMs;
    }

    public void setReadTimeoutMs(int readTimeoutMs) {
        this.readTimeoutMs = readTimeoutMs;
    }
}
