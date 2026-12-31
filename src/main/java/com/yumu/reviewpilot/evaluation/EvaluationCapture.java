package com.yumu.reviewpilot.evaluation;
import java.util.List;
import com.yumu.reviewpilot.domain.Severity;
public record EvaluationCapture(String batchId,int datasetVersion,String datasetFingerprint,String configurationFingerprint,String promptVersion,String model,List<Row> rows){
 public record Observation(int id,String filePath,int lineNumber,Severity severity,String defectCategory){}
 public record Row(String caseId,String inputFingerprint,boolean succeeded,List<Observation> observations,Integer promptTokens,Integer completionTokens,long latencyMs,int attempts,int invalid,int duplicate,int capped,String providerModel,boolean providerModelReported){}
}
