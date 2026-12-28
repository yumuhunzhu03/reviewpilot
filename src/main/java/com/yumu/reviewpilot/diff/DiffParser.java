package com.yumu.reviewpilot.diff;

import com.yumu.reviewpilot.domain.ChangeType;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

/**
 * Parser for git-style unified diffs.
 *
 * <p>The parser deliberately keeps exact old/new line numbers. Later review
 * stages use them to reject LLM findings that point at lines which do not
 * exist in the submitted change.
 */
@Component
public class DiffParser {

    private static final Pattern GIT_HEADER = Pattern.compile("^diff --git a/(.+) b/(.+)$");
    private static final Pattern HUNK_HEADER = Pattern.compile(
            "^@@ -(\\d+)(?:,(\\d+))? \\+(\\d+)(?:,(\\d+))? @@(.*)$");

    public ParsedDiff parse(String diffText) {
        if (diffText == null || diffText.isBlank()) {
            throw new DiffParseException("Diff text is empty");
        }

        List<FileBuilder> files = new ArrayList<>();
        FileBuilder currentFile = null;
        HunkBuilder currentHunk = null;

        String[] lines = diffText.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String rawLine = lines[i];
            if (i == lines.length - 1 && rawLine.isEmpty()) {
                continue;
            }
            Matcher gitMatcher = GIT_HEADER.matcher(rawLine);
            if (gitMatcher.matches()) {
                finishHunk(currentFile, currentHunk);
                currentHunk = null;
                currentFile = new FileBuilder();
                currentFile.oldPath = gitMatcher.group(1);
                currentFile.newPath = gitMatcher.group(2);
                files.add(currentFile);
                continue;
            }

            if (rawLine.startsWith("--- ") && (currentFile == null || currentHunk == null)) {
                if (currentFile == null || !currentFile.hunks.isEmpty()) {
                    currentFile = new FileBuilder();
                    files.add(currentFile);
                }
                currentFile.oldPath = normalizePath(rawLine.substring(4).trim(), "a/");
                continue;
            }
            if (rawLine.startsWith("+++ ") && currentFile != null && currentHunk == null) {
                currentFile.newPath = normalizePath(rawLine.substring(4).trim(), "b/");
                continue;
            }

            if (currentFile == null) {
                continue;
            }

            if (rawLine.startsWith("new file mode")) {
                currentFile.oldPath = null;
                continue;
            }
            if (rawLine.startsWith("deleted file mode")) {
                currentFile.newPath = null;
                continue;
            }
            if (rawLine.startsWith("rename from ")) {
                currentFile.oldPath = rawLine.substring("rename from ".length()).trim();
                currentFile.renamed = true;
                continue;
            }
            if (rawLine.startsWith("rename to ")) {
                currentFile.newPath = rawLine.substring("rename to ".length()).trim();
                currentFile.renamed = true;
                continue;
            }
            if (rawLine.startsWith("Binary files ") || rawLine.equals("GIT binary patch")) {
                currentFile.binary = true;
                continue;
            }

            Matcher hunkMatcher = HUNK_HEADER.matcher(rawLine);
            if (hunkMatcher.matches()) {
                finishHunk(currentFile, currentHunk);
                currentHunk = new HunkBuilder(
                        Integer.parseInt(hunkMatcher.group(1)),
                        parseCount(hunkMatcher.group(2)),
                        Integer.parseInt(hunkMatcher.group(3)),
                        parseCount(hunkMatcher.group(4)),
                        rawLine);
                continue;
            }

            if (currentHunk != null && currentHunk.hasRemaining()) {
                if (rawLine.startsWith("\\")) {
                    continue;
                }
                currentHunk.add(rawLine);
                if (!currentHunk.hasRemaining()) {
                    finishHunk(currentFile, currentHunk);
                    currentHunk = null;
                }
            }
        }

        finishHunk(currentFile, currentHunk);

        if (files.isEmpty()) {
            throw new DiffParseException("No file changes found in diff");
        }
        return new ParsedDiff(files.stream().map(FileBuilder::build).toList());
    }

    private static int parseCount(String value) {
        return value == null ? 1 : Integer.parseInt(value);
    }

    private static String normalizePath(String path, String prefix) {
        String cleaned = path;
        int tab = cleaned.indexOf('\t');
        if (tab >= 0) {
            cleaned = cleaned.substring(0, tab);
        }
        if (cleaned.length() >= 2 && cleaned.startsWith("\"") && cleaned.endsWith("\"")) {
            cleaned = cleaned.substring(1, cleaned.length() - 1);
        }
        if (cleaned.equals("/dev/null")) {
            return null;
        }
        return cleaned.startsWith(prefix) ? cleaned.substring(prefix.length()) : cleaned;
    }

    private static void finishHunk(FileBuilder file, HunkBuilder hunk) {
        if (file == null || hunk == null) {
            return;
        }
        hunk.validate();
        file.hunks.add(hunk.build());
    }

    private static final class FileBuilder {
        private String oldPath;
        private String newPath;
        private boolean renamed;
        private boolean binary;
        private final List<ParsedHunk> hunks = new ArrayList<>();

        private ParsedFile build() {
            ChangeType type;
            if (binary) {
                type = ChangeType.BINARY;
            } else if (oldPath == null) {
                type = ChangeType.ADDED;
            } else if (newPath == null) {
                type = ChangeType.DELETED;
            } else if (renamed || !oldPath.equals(newPath)) {
                type = ChangeType.RENAMED;
            } else {
                type = ChangeType.MODIFIED;
            }
            return new ParsedFile(oldPath, newPath, type, binary, hunks);
        }
    }

    private static final class HunkBuilder {
        private final int oldStart;
        private final int oldCount;
        private final int newStart;
        private final int newCount;
        private final String header;
        private final List<ParsedLine> lines = new ArrayList<>();
        private int nextOldLine;
        private int nextNewLine;
        private int consumedOld;
        private int consumedNew;

        private HunkBuilder(int oldStart, int oldCount, int newStart, int newCount, String header) {
            this.oldStart = oldStart;
            this.oldCount = oldCount;
            this.newStart = newStart;
            this.newCount = newCount;
            this.header = header;
            this.nextOldLine = oldStart;
            this.nextNewLine = newStart;
        }

        private boolean hasRemaining() {
            return consumedOld < oldCount || consumedNew < newCount;
        }

        private void add(String rawLine) {
            if (rawLine.startsWith("+")) {
                lines.add(new ParsedLine(LineType.ADDED, null, nextNewLine++, rawLine.substring(1)));
                consumedNew++;
            } else if (rawLine.startsWith("-")) {
                lines.add(new ParsedLine(LineType.DELETED, nextOldLine++, null, rawLine.substring(1)));
                consumedOld++;
            } else if (rawLine.startsWith(" ") || rawLine.isEmpty()) {
                String content = rawLine.isEmpty() ? "" : rawLine.substring(1);
                lines.add(new ParsedLine(LineType.CONTEXT, nextOldLine++, nextNewLine++, content));
                consumedOld++;
                consumedNew++;
            } else {
                throw new DiffParseException("Unexpected diff line inside hunk: " + rawLine);
            }
            if (consumedOld > oldCount || consumedNew > newCount) {
                throw new DiffParseException("Hunk line count exceeds header: " + header);
            }
        }

        private void validate() {
            if (consumedOld != oldCount || consumedNew != newCount) {
                throw new DiffParseException("Incomplete hunk: " + header);
            }
        }

        private ParsedHunk build() {
            return new ParsedHunk(oldStart, oldCount, newStart, newCount, header, lines);
        }
    }
}
