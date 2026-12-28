package com.yumu.reviewpilot.diff;

public record ParsedLine(
        LineType type,
        Integer oldLineNumber,
        Integer newLineNumber,
        String content
) {
}
