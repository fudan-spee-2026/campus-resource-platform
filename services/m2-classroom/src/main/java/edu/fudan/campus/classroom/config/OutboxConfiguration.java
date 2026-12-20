package edu.fudan.campus.classroom.config;

import edu.fudan.campus.classroom.integration.OutboxPolicy;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(OutboxPolicy.class)
public class OutboxConfiguration { }
