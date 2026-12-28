package com.yumu.reviewpilot.rule;

import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.domain.Severity;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Component;

@Component
public class LargeChangeRule implements ReviewRule {

    static final int WARNING_THRESHOLD = 500;
    static final int ERROR_THRESHOLD = 1000;

    @Override
    public String id() {
        return "large-change";
    }

    @Override
    public List<FindingDraft> inspect(ParsedDiff diff) {
        List<FindingDraft> findings = new ArrayList<>();
        for (var file : diff.files()) {
            String path = file.newPath() != null ? file.newPath() : file.oldPath();
            if (file.binary()) {
                findings.add(new FindingDraft(
                        id(), Severity.WARNING, path, null,
                        "Binary file changed",
                        "Binary files cannot be reviewed line by line and bloat repository history.",
                        path,
                        "Confirm the binary artifact belongs in Git; consider Git LFS or an external artifact store."));
                continue;
            }
            int changed = file.additions() + file.deletions();
            if (changed > WARNING_THRESHOLD) {
                findings.add(new FindingDraft(
                        id(),
                        changed > ERROR_THRESHOLD ? Severity.ERROR : Severity.WARNING,
                        path, null,
                        "Very large file change",
                        "This file changes " + changed + " lines (+" + file.additions()
                                + "/-" + file.deletions() + "), which is hard to review reliably.",
                        path + " +" + file.additions() + "/-" + file.deletions(),
                        "Split the change into smaller, independently reviewable commits or pull requests."));
            }
        }
        return findings;
    }
}
