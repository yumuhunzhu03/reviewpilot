package com.yumu.reviewpilot.rule;

import com.yumu.reviewpilot.diff.LineType;
import com.yumu.reviewpilot.diff.ParsedFile;
import com.yumu.reviewpilot.diff.ParsedLine;
import java.util.stream.Stream;

final class RuleSupport {

    private RuleSupport() {
    }

    record AddedLine(ParsedFile file, ParsedLine line) {
        String path() {
            return file.newPath() != null ? file.newPath() : file.oldPath();
        }

        String content() {
            return line.content();
        }

        Integer lineNumber() {
            return line.newLineNumber();
        }
    }

    static Stream<AddedLine> addedLines(ParsedFile file) {
        return file.hunks().stream()
                .flatMap(hunk -> hunk.lines().stream())
                .filter(line -> line.type() == LineType.ADDED)
                .map(line -> new AddedLine(file, line));
    }

    static String evidence(String content) {
        String trimmed = com.yumu.reviewpilot.config.SecretRedactor.redact(content).strip();
        return trimmed.length() <= 240 ? trimmed : trimmed.substring(0, 240) + "...";
    }
}
