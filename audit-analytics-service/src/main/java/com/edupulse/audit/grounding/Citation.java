package com.edupulse.audit.grounding;

/** A cited context block: the {@code [n]} marker used in the answer and where it comes from. */
public record Citation(int marker, String source, String version, Integer page, String snippet) {
}
