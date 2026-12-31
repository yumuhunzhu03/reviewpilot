package com.yumu.reviewpilot.evaluation;

import tools.jackson.databind.ObjectMapper;
import com.yumu.reviewpilot.diff.DiffParser;
import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.evaluation.EvaluationDataset.EvaluationCase;
import com.yumu.reviewpilot.evaluation.EvaluationDataset.ExpectedFinding;
import com.yumu.reviewpilot.llm.LlmReviewResult;
import com.yumu.reviewpilot.llm.OpenAiCompatibleLlmReviewer;
import com.yumu.reviewpilot.rule.FindingDraft;
import com.yumu.reviewpilot.rule.RuleEngine;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.stereotype.Component;

/**
 * Runs the seeded-defect evaluation set in rules-only, LLM-only, or hybrid
 * mode and computes precision/recall/F1. A predicted finding counts as a
 * true positive when it points at the same file and line as a labelled
 * defect (one-to-one matching). This location-based matching is simple and
 * reproducible; it does not judge whether the explanation text is correct.
 */
@Component
public class EvaluationRunner {

    private final ObjectMapper objectMapper;
    private final DiffParser diffParser;
    private final RuleEngine ruleEngine;
    private final OpenAiCompatibleLlmReviewer llmReviewer;
    private volatile EvaluationDataset dataset;

    public EvaluationRunner(ObjectMapper objectMapper,
                            DiffParser diffParser,
                            RuleEngine ruleEngine,
                            OpenAiCompatibleLlmReviewer llmReviewer) {
        this.objectMapper = objectMapper;
        this.diffParser = diffParser;
        this.ruleEngine = ruleEngine;
        this.llmReviewer = llmReviewer;
    }

    public EvaluationDataset dataset() {
        EvaluationDataset local = dataset;
        if (local == null) {
            synchronized (this) {
                if (dataset == null) {
                    dataset = loadDataset();
                }
                local = dataset;
            }
        }
        return local;
    }

    private EvaluationDataset loadDataset() {
        try (InputStream in = getClass().getResourceAsStream("/evaluation/cases.json")) {
            if (in == null) {
                throw new IllegalStateException("Evaluation dataset not found on classpath");
            }
            EvaluationDataset loaded = objectMapper.readValue(in, EvaluationDataset.class);
            List<EvaluationCase> cases = loaded.cases().stream()
                    .map(c -> new EvaluationCase(c.id(), c.category(), c.title(),
                            substituteFakeSecrets(c.diff()), c.expected()))
                    .toList();
            return new EvaluationDataset(loaded.version(), cases);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load evaluation dataset", ex);
        }
    }

    /**
     * The dataset stores placeholders instead of credential-shaped strings so
     * secret scanners do not flag the repository; the fake values are
     * assembled here at load time.
     */
    private static String substituteFakeSecrets(String diff) {
        return diff
                .replace("{{FAKE_API_KEY}}", "sk-" + "live-" + "1234567890abcdef1234567890")
                .replace("{{FAKE_PASSWORD}}", "correct-" + "horse-" + "battery-staple")
                .replace("{{FAKE_BEARER_TOKEN}}", "abcdef" + "1234567890abcdef1234567890")
                .replace("{{FAKE_GITHUB_TOKEN}}", "ghp_" + "1234567890abcdef1234567890abcdef12");
    }

    public EvaluationCapture capture(){
        if(!llmReviewer.isConfigured())throw new IllegalStateException("LLM not configured");
        EvaluationDataset data=dataset();
        String scope="evaluation-"+java.util.UUID.randomUUID();
        List<EvaluationCapture.Row> rows=new ArrayList<>();
        String configuration=llmReviewer.configurationFingerprint();
        for(EvaluationCase c:data.cases()){
            long started=System.nanoTime();ParsedDiff parsed=diffParser.parse(c.diff());String input=llmReviewer.inputFingerprint(parsed);
            try{
                LlmReviewResult result=llmReviewer.review(parsed,scope);
                List<EvaluationCapture.Observation> observations=new ArrayList<>();
                int id=0;
                for(FindingDraft f:result.findings())observations.add(new EvaluationCapture.Observation(++id,com.yumu.reviewpilot.config.SecretRedactor.redact(f.filePath()),f.lineNumber(),f.severity(),com.yumu.reviewpilot.rule.FindingMerge.category(f.defectCategory())));
                rows.add(new EvaluationCapture.Row(c.id(),input,true,List.copyOf(observations),result.promptTokens(),result.completionTokens(),result.latencyMs(),result.attempts(),result.invalidFindings(),result.duplicateFindings(),result.cappedFindings(),com.yumu.reviewpilot.config.SecretRedactor.cap(result.model(),128),result.providerModelReported()));
            }catch(com.yumu.reviewpilot.llm.LlmReviewException e){
                rows.add(new EvaluationCapture.Row(c.id(),input,false,List.of(),null,null,(System.nanoTime()-started)/1_000_000,e.attempts(),0,0,0,null,false));
            }
        }
        return new EvaluationCapture(scope,data.version(),fingerprint(data),configuration,llmReviewer.promptVersion(),llmReviewer.model(),List.copyOf(rows));
    }

    public EvaluationResult run(EvaluationMode mode){
        if(mode==EvaluationMode.RULES)return score(mode,null,false);
        if(!llmReviewer.isConfigured())return new EvaluationResult(mode,"SKIPPED_LLM_NOT_CONFIGURED",dataset().cases().size(),0,0,0,0,0,0,0,0,0,0,null,null,0,List.of(),0,dataset().cases().size(),0,0,0,0,0);
        return score(mode,capture(),false);
    }
    public PairedEvaluation replay(EvaluationCapture capture){
        validateCapture(capture);
        long start=System.nanoTime();
        EvaluationResult rules=score(EvaluationMode.RULES,null,false);
        EvaluationResult llm=score(EvaluationMode.LLM,capture,true);
        EvaluationResult hybrid=score(EvaluationMode.HYBRID,capture,true);
        long captureMs=capture.rows().stream().mapToLong(EvaluationCapture.Row::latencyMs).sum();
        Long in=sum(capture.rows().stream().map(EvaluationCapture.Row::promptTokens).toList()),out=sum(capture.rows().stream().map(EvaluationCapture.Row::completionTokens).toList());
        return new PairedEvaluation(capture.batchId(),rules,llm,hybrid,captureMs,(System.nanoTime()-start)/1_000_000,in,out,capture.rows().stream().mapToInt(EvaluationCapture.Row::attempts).sum(),0,"UNVERIFIED_IMPORTED_CAPTURE");
    }
    private void validateCapture(EvaluationCapture capture){
        if(capture==null||capture.rows()==null||capture.batchId()==null||capture.batchId().length()>100||
           capture.datasetVersion()!=dataset().version()||!Objects.equals(capture.datasetFingerprint(),fingerprint(dataset()))||
           !Objects.equals(capture.configurationFingerprint(),llmReviewer.configurationFingerprint())||!Objects.equals(capture.promptVersion(),llmReviewer.promptVersion())||
           !Objects.equals(capture.model(),llmReviewer.model())||capture.rows().size()!=dataset().cases().size())throw new IllegalArgumentException("Capture inputs do not match this evaluator");
        Map<String,EvaluationCapture.Row> indexed=new java.util.HashMap<>();
        for(var row:capture.rows())if(row==null||indexed.putIfAbsent(row.caseId(),row)!=null||!row.succeeded()||row.observations()==null||row.observations().size()>50||row.attempts()<=0||row.attempts()>6||row.latencyMs()<0||row.latencyMs()>86_400_000||row.invalid()<0||row.invalid()>100000||row.duplicate()<0||row.duplicate()>100000||row.capped()<0||row.capped()>100000||row.providerModel()==null||row.providerModel().isBlank()||row.providerModel().length()>128||
                (row.promptTokens()!=null&&(row.promptTokens()<0||row.promptTokens()>1_000_000))||(row.completionTokens()!=null&&(row.completionTokens()<0||row.completionTokens()>1_000_000)))throw new IllegalArgumentException("Capture has missing, duplicate or failed cases");
        for(EvaluationCase c:dataset().cases()){
            var row=indexed.get(c.id());ParsedDiff parsed=diffParser.parse(c.diff());
            if(row==null||!Objects.equals(row.inputFingerprint(),llmReviewer.inputFingerprint(parsed)))throw new IllegalArgumentException("Capture diff fingerprint mismatch");
            Set<Integer> ids=new java.util.HashSet<>();
            for(var obs:row.observations())if(obs==null||obs.id()<=0||!ids.add(obs.id())||obs.severity()==null||obs.filePath()==null||obs.lineNumber()<=0||
                !Objects.equals(obs.defectCategory(),com.yumu.reviewpilot.rule.FindingMerge.category(obs.defectCategory()))||
                !llmReviewer.visibleLocation(parsed,obs.filePath(),obs.lineNumber()))throw new IllegalArgumentException("Capture finding location or identifier invalid");
        }
    }
    private EvaluationResult score(EvaluationMode mode,EvaluationCapture capture,boolean replay){
        var data=dataset();Map<String,EvaluationCapture.Row> records=new java.util.HashMap<>();
        if(capture!=null)for(var row:capture.rows())records.put(row.caseId(),row);
        List<EvaluationResult.CaseResult> cases=new ArrayList<>();
        int expected=0,predicted=0,tp=0,fp=0,fn=0,evaluated=0,failed=0,attempts=0,invalid=0,duplicate=0,capped=0,merged=0;
        long latency=0;Long in=null,out=null;
        for(EvaluationCase c:data.cases()){
            long start=System.nanoTime();var row=records.get(c.id());
            if(mode!=EvaluationMode.RULES){
                if(row==null||!row.succeeded()){
                    failed++;if(row!=null){attempts+=row.attempts();latency+=row.latencyMs();}
                    cases.add(new EvaluationResult.CaseResult(c.id(),c.expected().size(),0,0,0,0,"FAILED"));continue;
                }
                attempts+=row.attempts();invalid+=row.invalid();duplicate+=row.duplicate();capped+=row.capped();
                if(!replay){if(row.promptTokens()!=null)in=(in==null?0L:in)+row.promptTokens();if(row.completionTokens()!=null)out=(out==null?0L:out)+row.completionTokens();latency+=row.latencyMs();}
            }
            List<FindingDraft> rules=mode==EvaluationMode.LLM?List.of():ruleEngine.review(diffParser.parse(c.diff()));
            List<FindingDraft> findings=new ArrayList<>(rules);
            if(mode!=EvaluationMode.RULES)for(var obs:row.observations()){
                FindingDraft draft=new FindingDraft("llm-review",obs.severity(),obs.filePath(),obs.lineNumber(),"captured "+obs.id(),"captured",null,null,obs.defectCategory());
                if(mode==EvaluationMode.HYBRID&&com.yumu.reviewpilot.rule.FindingMerge.coveredByRule(rules,draft)){merged++;continue;}findings.add(draft);
            }
            int[] counts=match(c.expected(),findings);expected+=c.expected().size();predicted+=findings.size();tp+=counts[0];fp+=counts[1];fn+=counts[2];evaluated++;
            cases.add(new EvaluationResult.CaseResult(c.id(),c.expected().size(),findings.size(),counts[0],counts[1],counts[2],"COMPLETED"));
            latency+=(System.nanoTime()-start)/1_000_000;
        }
        double p=predicted==0?0:(double)tp/predicted,recall=expected==0?0:(double)tp/expected,f1=p+recall==0?0:2*p*recall/(p+recall);
        return new EvaluationResult(mode,failed==0?"COMPLETED":"PARTIAL",data.cases().size(),expected,predicted,tp,fp,fn,p,recall,f1,latency,evaluated==0?0:(double)latency/evaluated,in,out,invalid+duplicate+capped+merged,List.copyOf(cases),evaluated,failed,replay?0:attempts,invalid,duplicate,capped,merged);
    }
    private static Long sum(List<Integer> values){if(values.stream().allMatch(Objects::isNull))return null;return values.stream().filter(Objects::nonNull).mapToLong(Integer::longValue).sum();}
    private String fingerprint(EvaluationDataset d){
        try{
            var md=java.security.MessageDigest.getInstance("SHA-256");
            md.update("review-score-v3".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            md.update(objectMapper.writeValueAsBytes(d));
            return java.util.HexFormat.of().formatHex(md.digest());
        }catch(Exception e){throw new IllegalStateException("Cannot fingerprint evaluation inputs",e);}
    }

    /** Returns {truePositives, falsePositives, falseNegatives}. */
    static int[] match(List<ExpectedFinding> expected, List<FindingDraft> predicted) {
        boolean[] used = new boolean[predicted.size()];
        int tp = 0;
        for (ExpectedFinding exp : expected) {
            for (int i = 0; i < predicted.size(); i++) {
                if (used[i]) {
                    continue;
                }
                FindingDraft pred = predicted.get(i);
                if (Objects.equals(exp.filePath(), pred.filePath())
                        && Objects.equals(exp.lineNumber(), pred.lineNumber())) {
                    used[i] = true;
                    tp++;
                    break;
                }
            }
        }
        return new int[]{tp, predicted.size() - tp, expected.size() - tp};
    }

    private static int totalExpected(EvaluationDataset data) {
        return data.cases().stream().mapToInt(c -> c.expected().size()).sum();
    }
}
