package com.yumu.reviewpilot.config;
import org.springframework.boot.context.properties.ConfigurationProperties;
@ConfigurationProperties("reviewpilot.budget")
public record LlmBudgetProperties(long dailyTokens,long taskTokens,int dailyAttempts,int taskAttempts,int concurrency,int maxOutputTokens) {
    public LlmBudgetProperties {
        dailyTokens=Math.max(0,dailyTokens);taskTokens=Math.max(0,taskTokens);
        dailyAttempts=Math.max(0,dailyAttempts);taskAttempts=Math.max(0,taskAttempts);
        concurrency=Math.max(1,Math.min(4,concurrency));maxOutputTokens=Math.max(1,Math.min(4096,maxOutputTokens));
    }
}
