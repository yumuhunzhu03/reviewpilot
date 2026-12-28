package com.yumu.reviewpilot.rule;

import com.yumu.reviewpilot.diff.ParsedDiff;
import java.util.List;

public interface ReviewRule {

    String id();

    List<FindingDraft> inspect(ParsedDiff diff);
}
