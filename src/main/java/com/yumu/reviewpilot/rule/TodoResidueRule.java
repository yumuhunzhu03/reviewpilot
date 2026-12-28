package com.yumu.reviewpilot.rule;

import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.domain.Severity;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class TodoResidueRule implements ReviewRule {

    private static final Pattern TODO = Pattern.compile("\\b(TODO|FIXME|XXX|HACK)\\b");

    @Override
    public String id() {
        return "todo-residue";
    }

    @Override
    public List<FindingDraft> inspect(ParsedDiff diff) {
        return diff.files().stream()
                .flatMap(RuleSupport::addedLines)
                .filter(line -> TODO.matcher(line.content()).find())
                .map(line -> new FindingDraft(
                        id(), Severity.INFO, line.path(), line.lineNumber(),
                        "TODO/FIXME left in new code",
                        "New code introduces a TODO/FIXME marker. Untracked markers tend to become permanent.",
                        RuleSupport.evidence(line.content()),
                        "Resolve it now or link it to a tracked issue with an owner."))
                .toList();
    }
}
