package com.databuff.apm.web.tools.local;

import io.agentscope.core.tool.Tool;
import io.agentscope.core.tool.ToolParam;
import jakarta.annotation.PreDestroy;
import org.lionsoul.ip2region.service.Config;
import org.lionsoul.ip2region.service.ConfigBuilder;
import org.lionsoul.ip2region.service.Ip2Region;
import org.lionsoul.ip2region.xdb.InetAddressException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 离线 IP 地址归属地查询工具，基于 ip2region 官方开源库与官方 xdb 离线数据（数据版本 v3.16.0）。
 *
 * <p>支持 IPv4 与 IPv6；region 固定为 5 个字段：
 * 国家|省份|城市|ISP|ISO 国家码（中国为中文，海外为英文，无区县）。查询完全离线，不访问外部网络。
 * xdb 文件随应用打包在 classpath:ip2region/ 下，首次查询时按全量内存缓存方式懒加载。
 */
@Component
@Lazy
public class IpRegionTools {

    private static final Logger log = LoggerFactory.getLogger(IpRegionTools.class);

    private static final String V4_XDB_RESOURCE = "ip2region/ip2region_v4.xdb";
    private static final String V6_XDB_RESOURCE = "ip2region/ip2region_v6.xdb";
    private static final String UNKNOWN_FIELD = "0";

    private volatile Ip2Region ip2Region;

    @Tool(description = "Query offline IP geolocation for an IPv4 or IPv6 address. "
            + "Returns country, province, city, ISP and ISO country code (Chinese for China, English for overseas; no district). "
            + "Use this when you need to locate an IP from logs, traces, alarms or user input.")
    public Map<String, Object> queryIpRegion(
            @ToolParam(name = "ip", description = "IPv4 or IPv6 address to locate, for example 113.92.157.29 or 240e:3b7:3272:d8d0:db09:c067:8d59:539e")
            String ip) {
        String normalizedIp = normalizeIp(ip);
        if (normalizedIp == null) {
            return error("ip is required");
        }

        Ip2Region service;
        try {
            service = ip2Region();
        } catch (Exception e) {
            log.warn("Failed to initialize ip2region xdb data: {}", e.getMessage());
            return error("IP region database is unavailable: " + e.getMessage());
        }

        String region;
        try {
            region = service.search(normalizedIp);
        } catch (InetAddressException e) {
            return error("invalid IP address: " + normalizedIp);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return error("IP region query was interrupted");
        } catch (Exception e) {
            log.warn("Failed to query IP region for {}: {}", normalizedIp, e.getMessage());
            return error("IP region query failed: " + e.getMessage());
        }

        String[] fields = region == null ? new String[0] : region.split("\\|", -1);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", true);
        result.put("ip", normalizedIp);
        result.put("ipVersion", normalizedIp.indexOf(':') >= 0 ? "IPv6" : "IPv4");
        result.put("country", field(fields, 0));
        result.put("province", field(fields, 1));
        result.put("city", field(fields, 2));
        result.put("isp", field(fields, 3));
        result.put("isoCode", field(fields, 4));
        result.put("region", region == null ? "" : region);
        return result;
    }

    private Ip2Region ip2Region() throws Exception {
        Ip2Region current = ip2Region;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (ip2Region == null) {
                Config v4Config = buildConfig(V4_XDB_RESOURCE, false);
                Config v6Config = buildConfig(V6_XDB_RESOURCE, true);
                ip2Region = Ip2Region.create(v4Config, v6Config);
            }
            return ip2Region;
        }
    }

    private static Config buildConfig(String resource, boolean ipv6) throws Exception {
        try (InputStream inputStream = IpRegionTools.class.getClassLoader().getResourceAsStream(resource)) {
            if (inputStream == null) {
                throw new IOException("missing ip2region xdb resource: " + resource);
            }
            ConfigBuilder builder = Config.custom()
                    .setCachePolicy(Config.BufferCache)
                    .setXdbInputStream(inputStream);
            return ipv6 ? builder.asV6() : builder.asV4();
        }
    }

    @PreDestroy
    void close() {
        Ip2Region current = ip2Region;
        if (current == null) {
            return;
        }
        try {
            current.close();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.debug("Failed to close ip2region service: {}", e.getMessage());
        }
    }

    private static String normalizeIp(String ip) {
        if (ip == null) {
            return null;
        }
        String trimmed = ip.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String field(String[] fields, int index) {
        if (index >= fields.length) {
            return "";
        }
        String value = fields[index] == null ? "" : fields[index].trim();
        return UNKNOWN_FIELD.equals(value) ? "" : value;
    }

    private static Map<String, Object> error(String message) {
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("success", false);
        result.put("error", message);
        return result;
    }
}
