package com.yumu.reviewpilot.evaluation;
public record PairedEvaluation(String batchId,EvaluationResult rules,EvaluationResult llm,EvaluationResult hybrid,
    long captureLatencyMs,long replayLatencyMs,Long capturePromptTokens,Long captureCompletionTokens,int captureAttempts,int modelCallsDuringReplay,String evidenceStatus){}
