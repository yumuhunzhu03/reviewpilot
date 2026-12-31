package com.yumu.reviewpilot;

import com.yumu.reviewpilot.config.GitHubProperties;
import com.yumu.reviewpilot.config.LlmProperties;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableAsync;

@EnableAsync
@org.springframework.scheduling.annotation.EnableScheduling
@EnableConfigurationProperties({LlmProperties.class, GitHubProperties.class, com.yumu.reviewpilot.config.SecurityProperties.class, com.yumu.reviewpilot.config.LlmBudgetProperties.class})
@SpringBootApplication
public class ReviewPilotApplication {

    public static void main(String[] args) {
        SpringApplication.run(ReviewPilotApplication.class, args);
    }
}
