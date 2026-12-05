package com.edupulse.rag.preretrieval;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Component
public class MultiQueryExpander {
    private static final Logger log = LoggerFactory.getLogger(MultiQueryExpander.class);
    private final AlternativesProvider provider;

    @Autowired
    public MultiQueryExpander(ObjectProvider<AlternativesProvider> providers) {
        this(providers.getIfAvailable());
    }

    public MultiQueryExpander(AlternativesProvider provider) {
        this.provider = provider;
    }

    public List<String> expand(String expandedQuery) {
        long start = System.nanoTime();
        List<String> queries = searchQueries(expandedQuery);
        log.debug("Multi-query expansion took {} ns, searchQueries={}, alternatives={}",
                System.nanoTime() - start, queries.size(), Math.max(0, queries.size() - 1));
        return queries;
    }

    private List<String> searchQueries(String original) {
        if (original == null || original.isBlank()) {
            return List.of();
        }
        List<String> fallback = List.of(original);
        if (provider == null) {
            return fallback;
        }

        try {
            List<String> alternatives = provider.generate(original);
            if (alternatives == null) {
                return fallback;
            }
            List<String> queries = new ArrayList<>(fallback);
            Set<String> seen = new HashSet<>();
            seen.add(deduplicationKey(original));
            for (String alternative : alternatives) {
                if (alternative != null && !alternative.isBlank() && seen.add(deduplicationKey(alternative))) {
                    queries.add(alternative.strip());
                    if (queries.size() == 5) {
                        break;
                    }
                }
            }
            return queries.size() >= 4 ? List.copyOf(queries) : fallback;
        } catch (RuntimeException ex) {
            log.debug("Multi-query provider failed ({})", ex.getClass().getSimpleName());
            return fallback;
        }
    }

    private static String deduplicationKey(String query) {
        return query.strip().replaceAll("(?U)\\s+", " ").toLowerCase(Locale.ROOT);
    }

    @FunctionalInterface
    public interface AlternativesProvider {
        /**
         * Generate three or four alternative search phrasings in the question's language
         * (including Romanian and English), preserving intent, constraints and named entities.
         * Return individual phrasings without numbering or explanatory text.
         */
        List<String> generate(String expandedQuery);
    }
}
