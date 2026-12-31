package com.yumu.reviewpilot.rule;

import com.yumu.reviewpilot.diff.LineType;
import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.diff.ParsedLine;
import com.yumu.reviewpilot.domain.Severity;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
public class SwallowedExceptionRule implements ReviewRule {

    private static final Pattern CATCH = Pattern.compile("\\bcatch\\s*\\([^)]*\\)\\s*\\{?\\s*$");
    private static final Pattern EMPTY_CATCH = Pattern.compile("\\bcatch\\s*\\([^)]*\\)\\s*\\{\\s*\\}");

    @Override
    public String id() {
        return "swallowed-exception";
    }

    @Override
    public List<FindingDraft> inspect(ParsedDiff diff) {
        List<FindingDraft> findings = new ArrayList<>();
        for (var file : diff.files()) {
            String path = file.newPath() != null ? file.newPath() : file.oldPath();
            for (var hunk : file.hunks()) {
                List<ParsedLine> lines = hunk.lines();
                for (int i = 0; i < lines.size(); i++) {
                    ParsedLine line = lines.get(i);
                    if (line.type() != LineType.ADDED) {
                        continue;
                    }
                    String content = line.content();
                    if (EMPTY_CATCH.matcher(content).find()) {
                        findings.add(finding(path, line));
                    } else if (CATCH.matcher(content.strip()).find() && nextBodyIsEmpty(lines, i)) {
                        findings.add(finding(path, line));
                    }
                }
            }
        }
        return findings;
    }

    private FindingDraft finding(String path, ParsedLine line) {
        return new FindingDraft(
                id(), Severity.WARNING, path, line.newLineNumber(),
                "Exception appears to be swallowed",
                "An empty catch block (or one that only prints a stack trace) hides failures and makes production issues hard to diagnose.",
                RuleSupport.evidence(line.content()),
                "Log the exception with context, handle it explicitly, or rethrow it as a domain exception.");
    }

    private static boolean nextBodyIsEmpty(List<ParsedLine> lines, int catchIndex) {
        for (int i = catchIndex + 1; i < lines.size(); i++) {
            if(lines.get(i).type()==LineType.DELETED)continue;
            String next = lines.get(i).content().strip();
            if (next.isEmpty() || next.startsWith("//")) {
                continue;
            }
            if (next.equals("}")) {
                return true;
            }
            if (next.contains("printStackTrace()")) {
                return nextNonBlankIsClosingBrace(lines, i);
            }
            return false;
        }
        return false;
    }

    private static boolean nextNonBlankIsClosingBrace(List<ParsedLine> lines, int index) {
        for (int i = index + 1; i < lines.size(); i++) {
            if(lines.get(i).type()==LineType.DELETED)continue;
            String next = lines.get(i).content().strip();
            if (next.isEmpty() || next.startsWith("//")) {
                continue;
            }
            return next.equals("}");
        }
        return false;
    }
}
