package com.databuff.apm.web.tools.local;

import com.databuff.apm.web.config.WechatWorkProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class WechatWorkToolsTest {

    private WechatWorkTools tools;

    @BeforeEach
    void setUp() {
        WechatWorkProperties properties = new WechatWorkProperties();
        tools = new WechatWorkTools(properties, new ObjectMapper());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> result(String json) {
        try {
            return new ObjectMapper().readValue(json, Map.class);
        } catch (Exception e) {
            throw new AssertionError(e);
        }
    }

    @Test
    void sendMessageRejectsBlankContent() {
        Map<String, Object> r = result(tools.sendWechatWorkMessage(" ", "user1", null, null, null, null, null, null));
        assertThat(r).containsEntry("success", false);
        assertThat(r.get("error")).asString().contains("content is required");
    }

    @Test
    void sendMessageRequiresUserOrPart() {
        Map<String, Object> r = result(tools.sendWechatWorkMessage("hello", null, null, null, null, null, null, null));
        assertThat(r).containsEntry("success", false);
        assertThat(r.get("error")).asString().contains("toUser or toPart");
    }

    @Test
    void sendMessageTextcardRequiresTitleAndUrl() {
        Map<String, Object> r = result(tools.sendWechatWorkMessage(
                "hi", "user1", null, "textcard", "title-only", null, null, null));
        assertThat(r).containsEntry("success", false);
        assertThat(r.get("error")).asString().contains("title and url are required");
    }

    @Test
    void sendByMobileRejectsBlankMobile() {
        Map<String, Object> r = result(tools.sendWechatWorkMessageByMobile(
                "hello", null, null, null, null, null, null));
        assertThat(r).containsEntry("success", false);
        assertThat(r.get("error")).asString().contains("toUserMobile is required");
    }

    @Test
    void queryUserIdRejectsBlankMobile() {
        Map<String, Object> r = result(tools.queryWechatWorkUserIdByMobile("  "));
        assertThat(r).containsEntry("success", false);
        assertThat(r.get("error")).asString().contains("mobile is required");
    }

    @Test
    void botMessageRequiresWebhookKey() {
        Map<String, Object> r = result(tools.sendWechatWorkBotMessage(
                "hello", null, null, List.of(), List.of()));
        assertThat(r).containsEntry("success", false);
        assertThat(r.get("error")).asString().contains("webhookKey is required");
    }

    @Test
    void disabledServiceReportsClearError() {
        WechatWorkProperties properties = new WechatWorkProperties();
        properties.setEnabled(false);
        WechatWorkTools disabled = new WechatWorkTools(properties, new ObjectMapper());
        Map<String, Object> r = result(disabled.queryWechatWorkUserIdByMobile("15009989877"));
        assertThat(r).containsEntry("success", false);
        assertThat(r.get("error")).asString().contains("disabled");
    }

    @Test
    void propertiesExposeDocumentDefaults() {
        WechatWorkProperties properties = new WechatWorkProperties();
        assertThat(properties.enabled()).isTrue();
        assertThat(properties.baseUrl()).isEqualTo("http://pub-ule-msg.http.prd.uledns.com/uleMsgWar");
        assertThat(properties.msgSource()).isEqualTo("pub/ule-msg-war");
    }
}
