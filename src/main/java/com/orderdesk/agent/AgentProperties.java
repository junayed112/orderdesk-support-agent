package com.orderdesk.agent;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/** {@code orderdesk.agent.*}: F09/F10 settings. */
@ConfigurationProperties("orderdesk.agent")
public record AgentProperties(
    @DefaultValue("0.6") double confidenceThreshold,
    @DefaultValue("600") int replyMaxChars,
    @DefaultValue("2") int personReplyHours,
    @DefaultValue("400") int maxTokensIntent,
    @DefaultValue("500") int maxTokensReply) {}
