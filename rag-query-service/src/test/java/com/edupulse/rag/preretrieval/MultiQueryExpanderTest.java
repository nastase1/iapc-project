package com.edupulse.rag.preretrieval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

class MultiQueryExpanderTest {
    @Test
    void preservesOriginalAndRemovesDuplicatesFromEnglishProviderOutput() {
        String question = "Who can see student records?";
        List<String> alternatives = List.of("Who may view student records?", "Who has access to student records?",
                "Who is permitted to see student records?", "Who is authorized to view student records?");
        var expander = new MultiQueryExpander(input -> {
            assertEquals(question, input);
            return Arrays.asList(null, " ", "who CAN see student records?", alternatives.getFirst(),
                    " WHO may   view student records? ", alternatives.get(1), alternatives.get(2),
                    alternatives.get(3), "Who is allowed to see student records?");
        });
        assertEquals(List.of(question, alternatives.get(0), alternatives.get(1),
                alternatives.get(2)), expander.expand(question));
    }

    @Test
    void acceptsAConfiguredVariantCount() {
        var expander = new MultiQueryExpander(input -> List.of("first", "second", "third", "fourth"), 4);
        assertEquals(List.of("original", "first", "second", "third", "fourth"), expander.expand("original"));
    }

    @Test
    void preservesRomanianQuestionAndAlternatives() {
        String question = "Cine poate consulta dosarele elevilor?";
        var alternatives = List.of("Cine are acces la dosarele elevilor?",
                "Cui i se permite să consulte dosarele elevilor?",
                "Cine este autorizat să vadă dosarele elevilor?");
        var expander = new MultiQueryExpander(input -> {
            assertEquals(question, input);
            return alternatives;
        });
        assertEquals(List.of(question, alternatives.get(0), alternatives.get(1), alternatives.get(2)),
                expander.expand(question));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" \t\n "})
    void skipsProviderForBlankInput(String question) {
        var expander = new MultiQueryExpander(input -> fail("Blank queries must not call the provider"));
        assertEquals(List.of(), expander.expand(question));
    }

    @Test
    void fallsBackWhenNoProviderBeanIsConfigured() {
        var beans = new DefaultListableBeanFactory();
        var expander = new MultiQueryExpander(beans.getBeanProvider(MultiQueryExpander.AlternativesProvider.class));
        assertEquals(List.of("GDPR"), expander.expand("GDPR"));
    }

    @Test
    void fallsBackWhenProviderThrows() {
        var expander = new MultiQueryExpander(input -> { throw new IllegalStateException("Unavailable"); });
        assertEquals(List.of("GDPR"), expander.expand("GDPR"));
    }

    @Test
    void fallsBackWhenProviderReturnsTooFewDistinctAlternatives() {
        var expander = new MultiQueryExpander(input -> List.of("GDPR", " gdpr ", " "));
        assertEquals(List.of("GDPR"), expander.expand("GDPR"));
    }
}
