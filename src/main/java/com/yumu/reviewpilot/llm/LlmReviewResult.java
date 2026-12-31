package com.yumu.reviewpilot.llm;

import com.yumu.reviewpilot.rule.FindingDraft;
import java.util.List;

public record LlmReviewResult(
        List<FindingDraft> findings,
        String model,
        String promptVersion,
        Integer promptTokens,
        Integer completionTokens,
        long latencyMs,
        int attempts,
        int droppedFindings, int invalidFindings,int duplicateFindings,int cappedFindings,boolean providerModelReported
) {
    public LlmReviewResult(List<FindingDraft> findings,String model,String promptVersion,Integer promptTokens,Integer completionTokens,long latencyMs,int attempts,int droppedFindings){this(findings,model,promptVersion,promptTokens,completionTokens,latencyMs,attempts,droppedFindings,droppedFindings,0,0,true);}
}
