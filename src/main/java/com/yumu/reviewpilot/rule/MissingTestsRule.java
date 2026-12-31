package com.yumu.reviewpilot.rule;

import com.yumu.reviewpilot.diff.ParsedDiff;
import com.yumu.reviewpilot.diff.ParsedFile;
import com.yumu.reviewpilot.domain.ChangeType;
import com.yumu.reviewpilot.domain.Severity;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

@Component
public class MissingTestsRule implements ReviewRule {

    private static final List<String> CODE_EXTENSIONS = List.of(
            ".java", ".kt", ".kts", ".js", ".jsx", ".ts", ".tsx",
            ".py", ".go", ".rb", ".php", ".cs", ".cpp", ".c", ".rs");

    @Override
    public String id() {
        return "missing-tests";
    }

    @Override
    public List<FindingDraft> inspect(ParsedDiff diff) {
        List<String> productionFiles = diff.files().stream()
                .filter(file -> file.changeType() != ChangeType.DELETED && !file.binary())
                .map(file -> file.newPath() != null ? file.newPath() : file.oldPath())
                .filter(path -> path != null && isProductionCode(path))
                .toList();
        boolean hasTestChange = diff.files().stream()
                .filter(file -> !file.binary() && file.changeType()!=ChangeType.DELETED && file.additions()>0)
                .map(file -> file.newPath() != null ? file.newPath() : file.oldPath())
                .anyMatch(path -> path != null && isTestFile(path));

        if (productionFiles.isEmpty() || hasTestChange) {
            return List.of();
        }
        return List.of(new FindingDraft(
                id(), Severity.WARNING, productionFiles.getFirst(), null,
                "Production code changed without tests",
                productionFiles.size() + " production file(s) changed but no test file was added or updated.",
                String.join(", ", productionFiles.stream().limit(5).toList()),
                "Add or update tests covering the changed behaviour, or explain why existing tests already cover it."));
    }

    static boolean isTestFile(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        String name = lower.substring(lower.lastIndexOf('/') + 1);
        return lower.contains("/test/")
                || lower.contains("/tests/")
                || lower.contains("__tests__")
                || name.endsWith("test.java")
                || name.endsWith("tests.java")
                || name.startsWith("test_")
                || name.endsWith("_test.go")
                || name.contains(".test.")
                || name.contains(".spec.");
    }

    private static boolean isProductionCode(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        return !isTestFile(path)
                && CODE_EXTENSIONS.stream().anyMatch(lower::endsWith);
    }
}
