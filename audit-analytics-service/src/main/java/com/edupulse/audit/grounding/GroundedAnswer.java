package com.edupulse.audit.grounding;

import java.util.List;

/** @param refused true when no answer was generated or the generated one was rejected as ungrounded */
public record GroundedAnswer(String answer, List<Citation> citations, boolean refused) {
}
