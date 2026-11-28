package com.edupulse.audit.eval;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

/** Guards the committed golden set: it must load, be big enough and only cite documents that exist. */
class GoldenSetFileTest {

    private static final Path GOLDEN = Path.of("eval", "golden-set.json");
    private static final Path SAMPLE_DOCS = Path.of("..", "sample-docs");

    @Test
    void committedGoldenSetIsValidAndLargeEnough() {
        GoldenSet set = GoldenSet.load(GOLDEN); // validates ids, questions and expectedSources

        long unanswerable = set.items().stream().filter(i -> !i.answerable()).count();
        assertThat(set.items()).hasSizeGreaterThanOrEqualTo(30);
        assertThat(unanswerable).isGreaterThanOrEqualTo(10);
    }

    @Test
    void everyExpectedSourceIsASampleDocument() {
        GoldenSet set = GoldenSet.load(GOLDEN);

        for (GoldenItem item : set.items()) {
            for (String source : item.expectedSources()) {
                assertThat(Files.exists(SAMPLE_DOCS.resolve(source)))
                        .as("%s cites missing document %s", item.id(), source).isTrue();
            }
        }
    }
}
