package com.edupulse.rag.retrieval;

import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtException;

import java.util.List;

/** Converts a signed gateway token into the scope accepted by the pgvector retriever. */
public final class RetrievalIdentityVerifier {
    private final JwtDecoder decoder;

    RetrievalIdentityVerifier(JwtDecoder decoder) {
        this.decoder = decoder;
    }

    public RankedChunkRetriever.SecurityContext verify(String token) {
        if (token == null || token.isBlank()) {
            throw new SecurityException("A verified retrieval identity is required.");
        }
        try {
            Jwt jwt = decoder.decode(token);
            if (jwt.getExpiresAt() == null || !(jwt.getClaims().get("roles") instanceof List<?> roles)
                    || roles.stream().noneMatch(RetrievalIdentityVerifier::allowedRole)) {
                throw new SecurityException("The token does not authorize document retrieval.");
            }
            required(jwt.getClaims().get("sub"));
            return RankedChunkRetriever.SecurityContext.verified(new Identity(
                    required(jwt.getClaims().get("tenant_id")), required(jwt.getClaims().get("org_unit"))));
        } catch (JwtException | IllegalArgumentException ex) {
            throw new SecurityException("The retrieval token is invalid.", ex);
        }
    }

    private static boolean allowedRole(Object role) {
        return "ROLE_ADMIN".equals(role) || "ROLE_COMPLIANCE_OFFICER".equals(role);
    }

    private static String required(Object claim) {
        if (!(claim instanceof String value) || value.isBlank()) {
            throw new SecurityException("The retrieval token is missing required identity claims.");
        }
        return value;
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
