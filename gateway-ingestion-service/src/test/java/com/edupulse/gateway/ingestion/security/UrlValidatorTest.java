package com.edupulse.gateway.ingestion.security;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class UrlValidatorTest {

    private final FetchPolicyProperties properties = new FetchPolicyProperties(
            Set.of("example.com", "europa.eu", "github.com"),
            true,
            10,
            5L * 1024 * 1024,
            3,
            List.of("text/html", "application/pdf", "text/plain", "text/markdown")
    );

    private final UrlValidator validator = new UrlValidator(properties);

    @Test
    void allowsHttpsUrlInAllowedDomain() {
        URI uri = validator.validate("https://example.com/docs/policy.html");
        assertThat(uri.getHost()).isEqualTo("example.com");
        assertThat(uri.getScheme()).isEqualTo("https");
    }

    @Test
    void allowsSubdomainsOfAllowedDomains() {
        URI uri = validator.validate("https://ec.europa.eu/law/document.pdf");
        assertThat(uri.getHost()).isEqualTo("ec.europa.eu");
    }

    @Test
    void rejectsHttpWhenHttpsOnly() {
        assertThatThrownBy(() -> validator.validate("http://example.com/docs"))
                .isInstanceOf(UrlSafetyException.class)
                .hasMessageContaining("Only HTTPS scheme is allowed");
    }

    @Test
    void rejectsNonAllowedDomains() {
        assertThatThrownBy(() -> validator.validate("https://evil-attacker.com/malicious.pdf"))
                .isInstanceOf(UrlSafetyException.class)
                .hasMessageContaining("not in the allowed domains list");
    }

    @Test
    void rejectsWhenAllowedDomainsEmptyFailClosed() {
        FetchPolicyProperties emptyProps = new FetchPolicyProperties(
                Set.of(),
                true,
                10,
                5L * 1024 * 1024,
                3,
                List.of("text/html")
        );
        UrlValidator strictValidator = new UrlValidator(emptyProps);

        assertThatThrownBy(() -> strictValidator.validate("https://example.com"))
                .isInstanceOf(UrlSafetyException.class)
                .hasMessageContaining("No allowed domains configured");
    }

    @Test
    void rejectsEmbeddedCredentials() {
        assertThatThrownBy(() -> validator.validate("https://user:password@example.com/secret"))
                .isInstanceOf(UrlSafetyException.class)
                .hasMessageContaining("Embedded credentials are not allowed");
    }

    @Test
    void rejectsLoopbackAndInternalIps() {
        FetchPolicyProperties ipAllowedProps = new FetchPolicyProperties(
                Set.of("127.0.0.1", "localhost", "169.254.169.254", "10.0.0.1"),
                false,
                10,
                5L * 1024 * 1024,
                3,
                List.of("text/html")
        );
        UrlValidator ipValidator = new UrlValidator(ipAllowedProps);

        assertThatThrownBy(() -> ipValidator.validate("http://127.0.0.1/metadata"))
                .isInstanceOf(UrlSafetyException.class)
                .hasMessageContaining("Blocked");

        assertThatThrownBy(() -> ipValidator.validate("http://169.254.169.254/latest/meta-data/"))
                .isInstanceOf(UrlSafetyException.class)
                .hasMessageContaining("Blocked");
    }
}
