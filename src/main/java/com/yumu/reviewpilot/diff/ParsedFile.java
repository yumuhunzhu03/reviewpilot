package com.yumu.reviewpilot.diff;

import com.yumu.reviewpilot.domain.ChangeType;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

public record ParsedFile(
        String oldPath,
        String newPath,
        ChangeType changeType,
        boolean binary,
        List<ParsedHunk> hunks
) {
    public ParsedFile {
        hunks = List.copyOf(hunks);
    }

    public int additions() {
        return count(LineType.ADDED);
    }

    public int deletions() {
        return count(LineType.DELETED);
    }

    public Set<Integer> addedLineNumbers() {
        return hunks.stream()
                .flatMap(hunk -> hunk.lines().stream())
                .filter(line -> line.type() == LineType.ADDED)
                .map(ParsedLine::newLineNumber)
                .collect(Collectors.toUnmodifiableSet());
    }

    /** Lines a finding may legitimately reference in the new version of the file. */
    public Set<Integer> reviewableLineNumbers() {
        return hunks.stream()
                .flatMap(hunk -> hunk.lines().stream())
                .filter(line -> line.newLineNumber() != null)
                .map(ParsedLine::newLineNumber)
                .collect(Collectors.toUnmodifiableSet());
    }

    private int count(LineType type) {
        return (int) hunks.stream()
                .flatMap(hunk -> hunk.lines().stream())
                .filter(line -> line.type() == type)
                .count();
    }
}
