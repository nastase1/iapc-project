package com.edupulse.rag.pipeline;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * @param stitchWindow    neighbors taken on each side of a retrieved chunk (0 disables stitching)
 * @param tokenBudget     maximum tokens of the stitched context sent to the model
 * @param minOverlapChars shortest text overlap between adjacent chunks that is removed when stitching
 */
@ConfigurationProperties(prefix = "rag.pipeline")
public record PipelineProperties(int stitchWindow, int tokenBudget, int minOverlapChars) {

    public PipelineProperties {
        stitchWindow = stitchWindow < 0 ? 1 : stitchWindow;
        tokenBudget = tokenBudget <= 0 ? 3000 : tokenBudget;
        minOverlapChars = minOverlapChars <= 0 ? 20 : minOverlapChars;
    }
}
