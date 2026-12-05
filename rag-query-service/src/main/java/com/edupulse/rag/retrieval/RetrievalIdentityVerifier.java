package com.edupulse.rag.retrieval;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.time.Instant;
import java.util.List;

/** Converts a signed gateway token into the scope accepted by the pgvector retriever. */
public final class RetrievalIdentityVerifier {
    private final JwtDecoder decoder;

    RetrievalIdentityVerifier(JwtDecoder decoder) {
        this.decoder = decoder;
    }

    public RankedChunkRetriever.SecurityContext verify(String token) {
        if (token == null || token.isBlank()) {
            throw new InvalidTokenException();
        }
        Jwt jwt;
        try {
            jwt = decoder.decode(token);
        } catch (JwtException | IllegalArgumentException ex) {
            throw new InvalidTokenException(ex);
        }
        if (jwt.getExpiresAt() == null || !jwt.getExpiresAt().isAfter(Instant.now())) {
            throw new InvalidTokenException();
        }
        if (!(jwt.getClaims().get("roles") instanceof List<?> roles)
                || roles.stream().noneMatch(RetrievalIdentityVerifier::allowedRole)) {
            throw new RetrievalAccessDeniedException();
        }
        required(jwt.getClaims().get("sub"));
        return RankedChunkRetriever.SecurityContext.verified(new Identity(
                required(jwt.getClaims().get("tenant_id")), required(jwt.getClaims().get("org_unit"))));
    }

    private static boolean allowedRole(Object role) {
        return "ROLE_ADMIN".equals(role) || "ROLE_COMPLIANCE_OFFICER".equals(role);
    }

    private static String required(Object claim) {
        if (!(claim instanceof String value) || value.isBlank()) {
            throw new RetrievalAccessDeniedException();
        }
        return value;
    }

    public static final class InvalidTokenException extends SecurityException {
        private InvalidTokenException() {
            super("A valid bearer token is required.");
        }

        private InvalidTokenException(Throwable cause) {
            super("A valid bearer token is required.", cause);
        }
    }

    public static final class RetrievalAccessDeniedException extends SecurityException {
        private RetrievalAccessDeniedException() {
            super("The token does not authorize document retrieval.");
        }
    }

    static final class Identity {
        private final String tenantId;
        private final String orgUnit;

        private Identity(String tenantId, String orgUnit) {
            this.tenantId = tenantId;
            this.orgUnit = orgUnit;
        }

        String tenantId() { return tenantId; }

        String orgUnit() { return orgUnit; }
    }
}
