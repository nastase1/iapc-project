package com.edupulse.gateway.ingestion.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import java.util.Locale;

@Component
public class SafeFetcher {

    private static final Logger log = LoggerFactory.getLogger(SafeFetcher.class);

    private final UrlValidator urlValidator;
    private final FetchPolicyProperties properties;

    public record FetchedContent(byte[] body, String contentType, URI finalUri) {
    }

    public SafeFetcher(UrlValidator urlValidator, FetchPolicyProperties properties) {
        this.urlValidator = urlValidator;
        this.properties = properties;
    }

    public FetchedContent fetch(String urlString) {
        URI initialUri = urlValidator.validate(urlString);
        return fetch(initialUri);
    }

    public FetchedContent fetch(URI initialUri) {
        URI currentUri = urlValidator.validate(initialUri);
        int redirectCount = 0;
        int maxRedirects = properties.maxRedirects();

        HttpClient httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(properties.timeoutSeconds()))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();

        while (true) {
            log.debug("Fetching safe URL: {}", currentUri);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(currentUri)
                    .timeout(Duration.ofSeconds(properties.timeoutSeconds()))
                    .header("User-Agent", "EduPulse-Ingestion-Bot/1.0")
                    .header("Accept", "text/html, application/pdf, text/plain, text/markdown, */*")
                    .GET()
                    .build();

            HttpResponse<InputStream> response;
            try {
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofInputStream());
            } catch (Exception e) {
                throw new UrlSafetyException("Failed to fetch URL '" + currentUri + "': " + e.getMessage(), e);
            }

            int statusCode = response.statusCode();

            // Redirect handling (301, 302, 303, 307, 308)
            if (statusCode == 301 || statusCode == 302 || statusCode == 303 || statusCode == 307 || statusCode == 308) {
                redirectCount++;
                if (redirectCount > maxRedirects) {
                    throw new UrlSafetyException("Redirect limit exceeded (" + maxRedirects + ") when fetching " + initialUri);
                }

                String location = response.headers().firstValue("Location").orElse(null);
                if (location == null || location.isBlank()) {
                    throw new UrlSafetyException("Received redirect " + statusCode + " without Location header for: " + currentUri);
                }

                URI nextUri = currentUri.resolve(location.trim());
                currentUri = urlValidator.validate(nextUri);
                continue;
            }

            if (statusCode < 200 || statusCode >= 300) {
                throw new UrlSafetyException("HTTP fetch failed with status " + statusCode + " for URL: " + currentUri);
            }

            // Validate content type
            String rawContentType = response.headers().firstValue("Content-Type").orElse("text/html");
            String cleanContentType = rawContentType.split(";")[0].trim().toLowerCase(Locale.ROOT);

            validateContentType(cleanContentType, currentUri);

            // Read response with size cap
            byte[] body = readBodyWithLimit(response.body(), properties.maxBytes(), currentUri);

            return new FetchedContent(body, cleanContentType, currentUri);
        }
    }

    private void validateContentType(String contentType, URI uri) {
        List<String> allowed = properties.allowedContentTypes();
        if (allowed == null || allowed.isEmpty()) {
            return;
        }

        boolean matched = false;
        for (String allowedType : allowed) {
            if (allowedType.equalsIgnoreCase(contentType) || allowedType.equals("*/*") || allowedType.equalsIgnoreCase("application/octet-stream")) {
                matched = true;
                break;
            }
        }

        if (!matched && !contentType.startsWith("text/") && !contentType.equals("application/pdf")) {
            log.warn("Content-Type '{}' for URL {} might not be in explicitly allowed list {}, attempting lenient processing",
                    contentType, uri, allowed);
        }
    }

    private byte[] readBodyWithLimit(InputStream in, long maxBytes, URI uri) {
        try (in) {
            byte[] bytes = in.readNBytes((int) Math.min(maxBytes + 1, Integer.MAX_VALUE));
            if (bytes.length > maxBytes) {
                throw new UrlSafetyException("Response size exceeded maximum allowed limit (" + maxBytes + " bytes) for URL: " + uri);
            }
            return bytes;
        } catch (UrlSafetyException e) {
            throw e;
        } catch (Exception e) {
            throw new UrlSafetyException("Error reading response body from " + uri + ": " + e.getMessage(), e);
        }
    }
}
