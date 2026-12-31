package com.yumu.reviewpilot.diff;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.yumu.reviewpilot.domain.ChangeType;
import org.junit.jupiter.api.Test;

class DiffParserTest {

    private final DiffParser parser = new DiffParser();

    @Test
    void parsesModifiedFileWithExactLineNumbers() {
        ParsedDiff diff = parser.parse("""
                diff --git a/src/A.java b/src/A.java
                --- a/src/A.java
                +++ b/src/A.java
                @@ -10,3 +10,4 @@ class A {
                  int a;
                -int b;
                +int c;
                +int d;
                  int e;
                """);

        assertThat(diff.files()).hasSize(1);
        ParsedFile file = diff.files().getFirst();
        assertThat(file.oldPath()).isEqualTo("src/A.java");
        assertThat(file.newPath()).isEqualTo("src/A.java");
        assertThat(file.changeType()).isEqualTo(ChangeType.MODIFIED);
        assertThat(file.additions()).isEqualTo(2);
        assertThat(file.deletions()).isEqualTo(1);
        assertThat(file.addedLineNumbers()).containsExactlyInAnyOrder(11, 12);
        assertThat(file.reviewableLineNumbers()).containsExactlyInAnyOrder(10, 11, 12, 13);
    }

    @Test
    void parsesAddedAndDeletedFiles() {
        ParsedDiff diff = parser.parse("""
                diff --git a/New.java b/New.java
                new file mode 100644
                --- /dev/null
                +++ b/New.java
                @@ -0,0 +1 @@
                +class New {}
                diff --git a/Old.java b/Old.java
                deleted file mode 100644
                --- a/Old.java
                +++ /dev/null
                @@ -1 +0,0 @@
                -class Old {}
                """);

        assertThat(diff.files()).extracting(ParsedFile::changeType)
                .containsExactly(ChangeType.ADDED, ChangeType.DELETED);
        assertThat(diff.totalAdditions()).isEqualTo(1);
        assertThat(diff.totalDeletions()).isEqualTo(1);
    }

    @Test
    void parsesRenameAndBinaryFiles() {
        ParsedDiff diff = parser.parse("""
                diff --git a/OldName.java b/NewName.java
                similarity index 90%
                rename from OldName.java
                rename to NewName.java
                --- a/OldName.java
                +++ b/NewName.java
                @@ -1 +1 @@
                -class OldName {}
                +class NewName {}
                diff --git a/logo.png b/logo.png
                Binary files a/logo.png and b/logo.png differ
                """);

        assertThat(diff.files()).extracting(ParsedFile::changeType)
                .containsExactly(ChangeType.RENAMED, ChangeType.BINARY);
        assertThat(diff.files().get(1).binary()).isTrue();
    }

    @Test
    void parsesPlainUnifiedDiffWithoutGitHeader() {
        ParsedDiff diff = parser.parse("""
                --- a/A.java
                +++ b/A.java
                @@ -1 +1 @@
                -class A {}
                +class A { int x; }
                """);

        assertThat(diff.files()).hasSize(1);
        assertThat(diff.files().getFirst().newPath()).isEqualTo("A.java");
    }

    @Test
    void rejectsIncompleteHunk() {
        assertThatThrownBy(() -> parser.parse("""
                diff --git a/A.java b/A.java
                --- a/A.java
                +++ b/A.java
                @@ -1,2 +1,2 @@
                 class A {}
                """))
                .isInstanceOf(DiffParseException.class)
                .hasMessageContaining("Incomplete hunk");
    }

    @Test
    void rejectsTextWithoutFileChanges() {
        assertThatThrownBy(() -> parser.parse("not a diff"))
                .isInstanceOf(DiffParseException.class)
                .hasMessageContaining("No file changes");
    }
    @Test void quotedUnicodeAndOrdinaryMultiFilePathsAreDecoded() {
        String d="diff --git \"a/src/\\344\\270\\255.java\" \"b/src/\\344\\270\\255.java\"\n--- \"a/src/\\344\\270\\255.java\"\n+++ \"b/src/\\344\\270\\255.java\"\n@@ -1 +1 @@\n-a\n+b\n";
        var p=new DiffParser().parse(d);
        assertThat(p.files().getFirst().newPath()).isEqualTo("src/中.java");
        String plain="--- a/one space.java\n+++ b/one space.java\n@@ -1 +1 @@\n-a\n+b\n--- a/two.java\n+++ b/two.java\n@@ -1 +1 @@\n-x\n+y\n";
        assertThat(new DiffParser().parse(plain).files()).hasSize(2);
    }
}
