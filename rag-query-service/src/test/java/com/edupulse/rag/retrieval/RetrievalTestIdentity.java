package com.edupulse.rag.retrieval;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JOSEObjectType;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

import java.time.Instant;
import java.util.Date;
import java.util.List;

public final class RetrievalTestIdentity {
    static final String TEST_KEY = "local-test-signing-key-with-32-bytes";
    public static final RetrievalIdentityVerifier VERIFIER =
            new ConnectedRetrievalConfiguration().retrievalIdentityVerifier(TEST_KEY, "edupulse-gateway");

    private RetrievalTestIdentity() {}

    static RankedChunkRetriever.SecurityContext verify(String tenant, String orgUnit) {
        return VERIFIER.verify(token(tenant, orgUnit, List.of("ROLE_ADMIN"), "edupulse-gateway",
                Instant.now().plusSeconds(120)));
    }

    public static String token(String tenant, String orgUnit, List<String> roles, String issuer, Instant expiry) {
        var claims = new JWTClaimsSet.Builder().subject("fixture-user").issuer(issuer)
                .expirationTime(expiry == null ? null : Date.from(expiry)).claim("tenant_id", tenant)
                .claim("org_unit", orgUnit).claim("roles", roles).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims);
        try {
            jwt.sign(new MACSigner(TEST_KEY));
            return jwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException("Could not sign test token.", ex);
        }
    }
}
