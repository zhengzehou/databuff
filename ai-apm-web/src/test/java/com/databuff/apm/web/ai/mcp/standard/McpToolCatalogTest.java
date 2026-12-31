package com.databuff.apm.web.ai.mcp.standard;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class McpToolCatalogTest {

    @Test
    void exposesToolsWithSchemas() {
        McpToolCatalog catalog = new McpToolCatalog();

        assertThat(catalog.listTools()).isNotEmpty();
        assertThat(catalog.listTools())
                .extracting(McpToolCatalog.McpToolDefinition::name)
                .contains(
                        "getCurrentTimeRange",
                        "getTimeRangeAroundTime",
                        "drawTrendCharts",
                        "queryServicesAll",
                        "queryServicesByServiceType",
                        "queryServiceTopology",
                        "queryTraceListByCondition",
                        "queryTraceDetail",
                        "queryServiceAlarms",
                        "queryMetricData",
                        "queryLogTrend",
                        "queryLogDetail",
                        "queryLogsByTraceId",
                        "queryLogsBySpanId",
                        "inspectService");
        assertThat(catalog.listTools()).allSatisfy(tool -> {
            assertThat(tool.description()).isNotBlank();
            assertThat(tool.implementation()).isNotBlank();
            assertThat(tool.inputSchema()).isNotEmpty();
            assertThat(tool.inputSchema()).containsEntry("type", "object");
            assertThat(tool.inputSchema().get("properties")).isInstanceOf(Map.class);
        });
    }

    @Test
    void exposesWechatWorkTools() {
        McpToolCatalog catalog = new McpToolCatalog();

        assertThat(catalog.findByName("wechatWorkSendMessage"))
                .isPresent()
                .get()
                .extracting(McpToolCatalog.McpToolDefinition::implementation)
                .isEqualTo("wechatWorkTools.sendWechatWorkMessage");
        assertThat(catalog.findByName("wechatWorkSendMessageByMobile"))
                .isPresent()
                .get()
                .extracting(McpToolCatalog.McpToolDefinition::implementation)
                .isEqualTo("wechatWorkTools.sendWechatWorkMessageByMobile");
        assertThat(catalog.findByName("wechatWorkQueryUserIdByMobile"))
                .isPresent()
                .get()
                .extracting(McpToolCatalog.McpToolDefinition::implementation)
                .isEqualTo("wechatWorkTools.queryWechatWorkUserIdByMobile");
        assertThat(catalog.findByName("wechatWorkSendBotMessage"))
                .isPresent()
                .get()
                .extracting(McpToolCatalog.McpToolDefinition::implementation)
                .isEqualTo("wechatWorkTools.sendWechatWorkBotMessage");
    }

    @Test
    void mapsToolNamesToImplementations() {
        McpToolCatalog catalog = new McpToolCatalog();

        assertThat(catalog.findByName("queryServicesAll"))
                .isPresent()
                .get()
                .extracting(McpToolCatalog.McpToolDefinition::implementation)
                .isEqualTo("dataTools.queryServicesAll");
        assertThat(catalog.findByName("queryLogDetail"))
                .isPresent()
                .get()
                .extracting(McpToolCatalog.McpToolDefinition::implementation)
                .isEqualTo("logTools.queryLogDetail");
        assertThat(catalog.findByName("inspectService"))
                .isPresent()
                .get()
                .extracting(McpToolCatalog.McpToolDefinition::implementation)
                .isEqualTo("inspectTools.inspectService");
        assertThat(catalog.findByName("queryIpRegion"))
                .isPresent()
                .get()
                .extracting(McpToolCatalog.McpToolDefinition::implementation)
                .isEqualTo("ipRegionTools.queryIpRegion");
    }
}
