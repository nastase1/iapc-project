package com.edupulse.gateway.ingestion.security;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.List;
import java.util.Set;

@ConfigurationProperties(prefix = "edupulse.ingestion.fetch")
public record FetchPolicyProperties(
        Set<String> allowedDomains,
        Boolean httpsOnly,
        Integer timeoutSeconds,
        Long maxBytes,
        Integer maxRedirects,
        List<String> allowedContentTypes
) {
    public FetchPolicyProperties {
        allowedDomains = (allowedDomains == null) ? Set.of() : allowedDomains;
        httpsOnly = (httpsOnly == null) || httpsOnly;
        timeoutSeconds = (timeoutSeconds == null || timeoutSeconds <= 0) ? 10 : timeoutSeconds;
        maxBytes = (maxBytes == null || maxBytes <= 0) ? 5L * 1024 * 1024 : maxBytes; // 5 MB
        maxRedirects = (maxRedirects == null || maxRedirects < 0) ? 3 : maxRedirects;
        allowedContentTypes = (allowedContentTypes == null || allowedContentTypes.isEmpty())
                ? List.of("text/html", "application/pdf", "text/plain", "text/markdown", "application/octet-stream")
                : allowedContentTypes;
    }
}
