package com.edupulse.rag.retrieval;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Set;

import static com.edupulse.rag.retrieval.RetrievalTestIdentity.VERIFIER;
import static com.edupulse.rag.retrieval.RetrievalTestIdentity.token;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RetrievalIdentityVerifierTest {
    @Test
    void derivesConservativeScopeEvenForAnAdministrator() {
        var context = RetrievalTestIdentity.verify("tenant", "org");
        assertThat(context.tenantId()).isEqualTo("tenant");
        assertThat(context.orgUnit()).isEqualTo("org");
        assertThat(context.accessLevels()).isEqualTo(Set.of("PUBLIC"));
    }

    @Test
    void distinguishesInvalidCredentialsFromInsufficientScope() {
        Instant future = Instant.now().plusSeconds(120);
        var role = List.of("ROLE_COMPLIANCE_OFFICER");
        String signed = token("tenant", "org", role, "edupulse-gateway", future);
        int signature = signed.lastIndexOf('.') + 1;
        String tampered = signed.substring(0, signature) + (signed.charAt(signature) == 'A' ? 'B' : 'A')
                + signed.substring(signature + 1);
        for (String invalid : List.of("forged", tampered,
                token("tenant", "org", role, "another-issuer", future),
                token("tenant", "org", role, "edupulse-gateway", null),
                token("tenant", "org", role, "edupulse-gateway", Instant.now().minusSeconds(5)))) {
            assertThatThrownBy(() -> VERIFIER.verify(invalid))
                    .isInstanceOf(RetrievalIdentityVerifier.InvalidTokenException.class);
        }
        for (String unauthorized : List.of(token(null, "org", role, "edupulse-gateway", future),
                token("tenant", null, role, "edupulse-gateway", future),
                token("tenant", "org", List.of("ROLE_OTHER"), "edupulse-gateway", future))) {
            assertThatThrownBy(() -> VERIFIER.verify(unauthorized))
                    .isInstanceOf(RetrievalIdentityVerifier.RetrievalAccessDeniedException.class);
        }
    }
}
