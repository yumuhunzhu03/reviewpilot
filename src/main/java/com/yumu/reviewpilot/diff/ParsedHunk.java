package com.yumu.reviewpilot.diff;

import java.util.List;

public record ParsedHunk(
        int oldStart,
        int oldCount,
        int newStart,
        int newCount,
        String header,
        List<ParsedLine> lines
) {
    public ParsedHunk {
        lines = List.copyOf(lines);
    }
}
