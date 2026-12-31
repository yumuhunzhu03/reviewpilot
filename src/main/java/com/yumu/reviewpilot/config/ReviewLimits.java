package com.yumu.reviewpilot.config;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
@Component
public class ReviewLimits {
    public static final int RULE_FINDINGS=500;
    public final int activeJobs,storedJobs,totalIdentityRows,webhookActive,webhookRows;
    public ReviewLimits(@Value("${reviewpilot.limits.active:100}")int active,
                        @Value("${reviewpilot.limits.stored:1000}")int stored,
                        @Value("${reviewpilot.limits.identity-rows:100000}")int total,
                        @Value("${reviewpilot.limits.webhook-active:100}")int webhookActive,
                        @Value("${reviewpilot.limits.webhook-rows:10000}")int webhookRows){
        activeJobs=Math.max(1,Math.min(1000,active));storedJobs=Math.max(activeJobs,Math.min(10000,stored));
        totalIdentityRows=Math.max(storedJobs,Math.min(200000,total));this.webhookActive=Math.max(1,Math.min(1000,webhookActive));
        this.webhookRows=Math.max(this.webhookActive,Math.min(200000,webhookRows));
    }
}
