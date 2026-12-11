package com.databuff.apm.web.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** Enables configuration properties for the 企业微信 message tools. */
@Configuration
@EnableConfigurationProperties(WechatWorkProperties.class)
public class WechatConfiguration {
}
