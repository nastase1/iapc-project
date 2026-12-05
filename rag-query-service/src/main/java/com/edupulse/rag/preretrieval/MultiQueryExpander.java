package com.edupulse.rag.preretrieval;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Component
public class MultiQueryExpander {
    static final int DEFAULT_VARIANTS = 3;
    static final int MAX_VARIANTS = 8;
    private static final Logger log = LoggerFactory.getLogger(MultiQueryExpander.class);
    private final AlternativesProvider provider;
    private final int variants;

    @Autowired
    public MultiQueryExpander(ObjectProvider<AlternativesProvider> providers,
                              @Value("${rag.expansion.variants:" + DEFAULT_VARIANTS + "}") int variants) {
        this(providers.getIfAvailable(), variants);
    }

    public MultiQueryExpander(ObjectProvider<AlternativesProvider> providers) {
        this(providers, DEFAULT_VARIANTS);
    }

    public MultiQueryExpander(AlternativesProvider provider) {
        this(provider, DEFAULT_VARIANTS);
    }

    public MultiQueryExpander(AlternativesProvider provider, int variants) {
        validateVariants(variants);
        this.provider = provider;
        this.variants = variants;
    }

    static void validateVariants(int variants) {
        if (variants < 1 || variants > MAX_VARIANTS) {
            throw new IllegalArgumentException("rag.expansion.variants must be between 1 and " + MAX_VARIANTS + ".");
        }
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
                    if (queries.size() == variants + 1) {
                        return List.copyOf(queries);
                    }
                }
            }
            return fallback;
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
         * Generate alternative search phrasings in the question's language
         * (including Romanian and English), preserving intent, constraints and named entities.
         * Return individual phrasings without numbering or explanatory text.
         */
        List<String> generate(String expandedQuery);
    }
}
