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
    void rejectsInvalidExpiredAndUnauthorizedTokens() {
        Instant future = Instant.now().plusSeconds(120);
        var role = List.of("ROLE_COMPLIANCE_OFFICER");
        for (String invalid : List.of("forged", token(null, "org", role, "edupulse-gateway", future),
                token("tenant", null, role, "edupulse-gateway", future),
                token("tenant", "org", List.of("ROLE_OTHER"), "edupulse-gateway", future),
                token("tenant", "org", role, "another-issuer", future),
                token("tenant", "org", role, "edupulse-gateway", Instant.now().minusSeconds(120)))) {
            assertThatThrownBy(() -> VERIFIER.verify(invalid)).isInstanceOf(SecurityException.class);
        }
    }
}
