package com.orderdesk.agent;

import com.orderdesk.llm.RuleBasedFallback;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The code-only parts of F09/F10 as beans, configured from {@link AgentProperties}. */
@Configuration(proxyBeanMethods = false)
public class AgentConfig {

  @Bean
  RuleBasedFallback ruleBasedFallback() {
    return new RuleBasedFallback();
  }

  @Bean
  UnderstandingRules understandingRules(AgentProperties properties) {
    return new UnderstandingRules(properties.confidenceThreshold());
  }

  @Bean
  ReplyGuard replyGuard(AgentProperties properties) {
    return new ReplyGuard(properties.replyMaxChars(), properties.personReplyHours());
  }

  @Bean
  ReplyTemplates replyTemplates(AgentProperties properties) {
    return new ReplyTemplates(properties.personReplyHours());
  }
}
