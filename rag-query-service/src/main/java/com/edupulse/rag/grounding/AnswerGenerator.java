package com.edupulse.rag.grounding;

/** Calls the LLM. Kept behind an interface so grounding is testable without a model. */
public interface AnswerGenerator {
    String generate(String systemPrompt, String userPrompt);
}
