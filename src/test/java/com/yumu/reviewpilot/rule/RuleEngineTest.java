package com.yumu.reviewpilot.rule;

import static org.assertj.core.api.Assertions.assertThat;

import com.yumu.reviewpilot.diff.DiffParser;
import com.yumu.reviewpilot.domain.Severity;
import java.util.List;
import org.junit.jupiter.api.Test;

class RuleEngineTest {

    private final DiffParser parser = new DiffParser();
    private final RuleEngine engine = new RuleEngine(List.of(
            new SecretLeakRule(),
            new LargeChangeRule(),
            new MissingTestsRule(),
            new SwallowedExceptionRule(),
            new TodoResidueRule(),
            new DebugCodeRule()));

    @Test
    void flagsHardCodedSecretAndRedactsEvidence() {
        var findings = engine.review(parser.parse("""
                diff --git a/src/App.java b/src/App.java
                --- a/src/App.java
                +++ b/src/App.java
                @@ -1 +1,2 @@
                 class App {}
                +String apiKey = "sk-live-1234567890abcdef";
                """));

        assertThat(findings).anySatisfy(finding -> {
            assertThat(finding.ruleId()).isEqualTo("secret-leak");
            assertThat(finding.severity()).isEqualTo(Severity.CRITICAL);
            assertThat(finding.lineNumber()).isEqualTo(2);
            assertThat(finding.evidence()).doesNotContain("sk-live-1234567890abcdef");
            assertThat(finding.evidence()).contains("***");
        });
    }

    @Test
    void doesNotFlagEnvironmentVariableSecret() {
        var findings = engine.review(parser.parse("""
                diff --git a/src/App.java b/src/App.java
                --- a/src/App.java
                +++ b/src/App.java
                @@ -1 +1,2 @@
                 class App {}
                +String apiKey = System.getenv("LLM_API_KEY");
                """));

        assertThat(findings).noneMatch(finding -> finding.ruleId().equals("secret-leak"));
    }

    @Test
    void flagsMissingTestsTodoDebugAndSwallowedException() {
        var findings = engine.review(parser.parse("""
                diff --git a/src/Service.java b/src/Service.java
                --- a/src/Service.java
                +++ b/src/Service.java
                @@ -1,2 +1,7 @@
                 class Service {
                +  // TODO: handle retries
                +  void run() {
                +    try { work(); } catch (Exception e) {}
                +    System.out.println("done");
                +  }
                 }
                """));

        assertThat(findings).extracting(FindingDraft::ruleId)
                .contains("missing-tests", "todo-residue", "debug-code", "swallowed-exception");
    }

    @Test
    void testChangeSuppressesMissingTestsFinding() {
        var findings = engine.review(parser.parse("""
                diff --git a/src/Service.java b/src/Service.java
                --- a/src/Service.java
                +++ b/src/Service.java
                @@ -1 +1 @@
                -class Service {}
                +class Service { int x; }
                diff --git a/src/test/java/ServiceTest.java b/src/test/java/ServiceTest.java
                --- a/src/test/java/ServiceTest.java
                +++ b/src/test/java/ServiceTest.java
                @@ -1 +1 @@
                -class ServiceTest {}
                +class ServiceTest { int x; }
                """));

        assertThat(findings).noneMatch(finding -> finding.ruleId().equals("missing-tests"));
    }

    @Test
    void flagsLargeAndBinaryChanges() {
        StringBuilder diff = new StringBuilder("""
                diff --git a/src/Big.java b/src/Big.java
                --- a/src/Big.java
                +++ b/src/Big.java
                @@ -0,0 +1,501 @@
                """);
        for (int i = 0; i < 501; i++) {
            diff.append("+int x").append(i).append(";\n");
        }
        diff.append("""
                diff --git a/logo.png b/logo.png
                Binary files a/logo.png and b/logo.png differ
                """);

        var findings = engine.review(parser.parse(diff.toString()));

        assertThat(findings).filteredOn(finding -> finding.ruleId().equals("large-change"))
                .hasSize(2);
    }

    @Test
    void sortsBySeverityAndDeduplicates() {
        RuleEngine duplicateEngine = new RuleEngine(List.of(
                new TodoResidueRule(), new TodoResidueRule(), new SecretLeakRule()));
        var findings = duplicateEngine.review(parser.parse("""
                diff --git a/src/App.java b/src/App.java
                --- a/src/App.java
                +++ b/src/App.java
                @@ -1 +1,3 @@
                 class App {}
                +// TODO: later
                +String password = "correct-horse-battery";
                """));

        assertThat(findings).hasSize(2);
        assertThat(findings.getFirst().severity()).isEqualTo(Severity.CRITICAL);
        assertThat(findings.get(1).severity()).isEqualTo(Severity.INFO);
    }
    @Test void unrelatedPlaceholderAndDeletedTestsDoNotSuppressFindings(){
        String diff="diff --git a/src/A.java b/src/A.java\n--- a/src/A.java\n+++ b/src/A.java\n@@ -1 +1 @@\n-old\n+String password = \""+"LOCAL"+"AUDITMARKER123\"; // sample\n"+
                    "diff --git a/src/test/ATest.java b/src/test/ATest.java\ndeleted file mode 100644\n--- a/src/test/ATest.java\n+++ /dev/null\n@@ -1 +0,0 @@\n-test()\n";
        assertThat(engine.review(parser.parse(diff))).extracting(f->f.ruleId()).contains("secret-leak","missing-tests");
    }
}
