package com.yumu.reviewpilot.api;

import com.yumu.reviewpilot.evaluation.EvaluationMode;
import com.yumu.reviewpilot.evaluation.EvaluationResult;
import com.yumu.reviewpilot.evaluation.EvaluationRunner;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/evaluations")
public class EvaluationController {

    public record RunEvaluationRequest(EvaluationMode mode) {
    }

    private final EvaluationRunner runner;
    private final com.yumu.reviewpilot.config.SecurityProperties access;

    public EvaluationController(EvaluationRunner runner,com.yumu.reviewpilot.config.SecurityProperties access) {
        this.runner = runner;this.access=access;
    }

    @GetMapping("/dataset")
    public Map<String, Object> dataset() {
        var data = runner.dataset();
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("version", data.version());
        summary.put("cases", data.cases().size());
        summary.put("expectedFindings",
                data.cases().stream().mapToInt(c -> c.expected().size()).sum());
        summary.put("casesByCategory", data.cases().stream()
                .collect(Collectors.groupingBy(c -> c.category(), Collectors.counting())));
        return summary;
    }

    /**
     * Runs the evaluation synchronously. RULES is instant; LLM and HYBRID
     * make one model call per case, so they take longer and cost tokens.
     */
    @PostMapping("/capture")
    public com.yumu.reviewpilot.evaluation.EvaluationCapture capture(){
        if(!access.evaluationEnabled())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN,"Paid evaluation disabled");
        return runner.capture();
    }
    @PostMapping("/replay")
    public com.yumu.reviewpilot.evaluation.PairedEvaluation replay(@RequestBody com.yumu.reviewpilot.evaluation.EvaluationCapture capture){return runner.replay(capture);}

    @PostMapping("/run")
    public EvaluationResult run(@RequestBody(required = false) RunEvaluationRequest request) {
        EvaluationMode mode = request == null || request.mode() == null
                ? EvaluationMode.RULES : request.mode();
        if (mode != EvaluationMode.RULES && !access.evaluationEnabled()) throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.FORBIDDEN, "Paid evaluation disabled");
        return runner.run(mode);
    }
}
