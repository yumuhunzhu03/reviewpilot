package com.yumu.reviewpilot.rule;
import java.util.*;
public final class FindingMerge {
    private FindingMerge(){}
    public static final Set<String> RULE_CATEGORIES=Set.of("secret-leak","large-change","missing-tests","swallowed-exception","todo-residue","debug-code");
    public static String category(String raw){return raw!=null&&RULE_CATEGORIES.contains(raw)?raw:"other";}
    public static boolean coveredByRule(List<FindingDraft> rules,FindingDraft finding){
        return finding.lineNumber()!=null&&rules.stream().anyMatch(r->Objects.equals(r.filePath(),finding.filePath())&&Objects.equals(r.lineNumber(),finding.lineNumber())&&r.ruleId().equals(finding.defectCategory()));
    }
}
