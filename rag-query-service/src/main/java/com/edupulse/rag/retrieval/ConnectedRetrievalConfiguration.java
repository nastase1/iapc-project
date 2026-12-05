package com.edupulse.rag.retrieval;

import com.edupulse.rag.preretrieval.MultiQueryExpander;
import org.springframework.ai.embedding.EmbeddingModel;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;

import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Configuration(proxyBeanMethods = false)
@Profile("connected")
class ConnectedRetrievalConfiguration {
    @Bean
    MultiQueryRetrieval multiQueryRetrieval(MultiQueryExpander expander, PgVectorRankedChunkRetriever retriever,
                                            ReciprocalRankFusion fusion) {
        return new MultiQueryRetrieval(expander, retriever, fusion);
    }

    @Bean
    RetrievalIdentityVerifier retrievalIdentityVerifier(@Value("${JWT_SECRET}") String secret,
                                                        @Value("${JWT_ISSUER:edupulse-gateway}") String issuer) {
        byte[] key = secret.getBytes(StandardCharsets.UTF_8);
        if (secret.isBlank() || key.length < 32 || issuer.isBlank()) {
            throw new IllegalStateException("Connected retrieval requires a JWT secret of at least 32 bytes and a JWT issuer.");
        }
        var decoder = NimbusJwtDecoder.withSecretKey(new SecretKeySpec(key, "HmacSHA256"))
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
        decoder.setJwtValidator(JwtValidators.createDefaultWithIssuer(issuer));
        return new RetrievalIdentityVerifier(decoder);
    }

    @Bean
    PgVectorRankedChunkRetriever pgVectorRankedChunkRetriever(
            NamedParameterJdbcOperations jdbc, EmbeddingModel embeddings,
            @Value("${rag.retrieval.top-k:20}") int topK,
            @Value("${spring.ai.openai.api-key}") String apiKey,
            @Value("${spring.ai.openai.embedding.options.model}") String model) {
        if (apiKey.isBlank() || "demo-key".equals(apiKey) || !"text-embedding-3-small".equals(model)) {
            throw new IllegalStateException("Connected retrieval requires an OpenAI API key and text-embedding-3-small.");
        }
        var retriever = new PgVectorRankedChunkRetriever(jdbc, embeddings, topK);
        try {
            Integer columns = jdbc.queryForObject("""
                    SELECT count(*) FROM pg_attribute
                    WHERE attrelid = 'public.vector_store'::regclass AND NOT attisdropped
                      AND ((attname = 'embedding' AND format_type(atttypid, atttypmod) = 'vector(1536)')
                        OR (attname = 'metadata' AND atttypid = 'json'::regtype)
                        OR (attname = 'content' AND atttypid = 'text'::regtype)
                        OR attname = 'id')
                    """, Map.of(), Integer.class);
            jdbc.queryForList("""
                    SELECT id, content, metadata, vector_norm(embedding),
                           pg_input_is_valid('1', 'integer')
                    FROM public.vector_store WHERE false
                    """, Map.of());
            if (!Integer.valueOf(4).equals(columns)) {
                throw new IllegalStateException("Connected retrieval requires public.vector_store with JSON metadata and vector(1536).");
            }
        } catch (DataAccessException ex) {
            throw new IllegalStateException("Connected retrieval could not read public.vector_store. Check PostgreSQL 16, pgvector and datasource configuration.", ex);
        }
        return retriever;
    }
}
