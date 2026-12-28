package com.yumu.reviewpilot.diff;

import java.util.List;

public record ParsedDiff(List<ParsedFile> files) {

    public ParsedDiff {
        files = List.copyOf(files);
    }

    public int totalAdditions() {
        return files.stream().mapToInt(ParsedFile::additions).sum();
    }

    public int totalDeletions() {
        return files.stream().mapToInt(ParsedFile::deletions).sum();
    }
}
