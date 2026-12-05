package com.edupulse.gateway.ingestion.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Locale;
import java.util.Set;

@Component
public class UrlValidator {

    private static final Logger log = LoggerFactory.getLogger(UrlValidator.class);

    private final FetchPolicyProperties properties;

    public UrlValidator(FetchPolicyProperties properties) {
        this.properties = properties;
    }

    public URI validate(String urlString) {
        if (urlString == null || urlString.isBlank()) {
            throw new UrlSafetyException("URL cannot be null or blank");
        }

        URI uri;
        try {
            uri = URI.create(urlString.trim());
        } catch (Exception e) {
            throw new UrlSafetyException("Malformed URL: " + urlString, e);
        }

        return validate(uri);
    }

    public URI validate(URI uri) {
        if (uri == null) {
            throw new UrlSafetyException("URI cannot be null");
        }

        String scheme = uri.getScheme();
        if (scheme == null) {
            throw new UrlSafetyException("Missing URL scheme in: " + uri);
        }
        scheme = scheme.toLowerCase(Locale.ROOT);

        if (properties.httpsOnly() && !"https".equals(scheme)) {
            throw new UrlSafetyException("Only HTTPS scheme is allowed by policy, got: " + scheme);
        }

        if (!"http".equals(scheme) && !"https".equals(scheme)) {
            throw new UrlSafetyException("Disallowed URL scheme: " + scheme);
        }

        if (uri.getUserInfo() != null) {
            throw new UrlSafetyException("Embedded credentials are not allowed in URL: " + uri);
        }

        String host = uri.getHost();
        if (host == null || host.isBlank()) {
            throw new UrlSafetyException("URL host is missing or invalid: " + uri);
        }
        host = host.toLowerCase(Locale.ROOT);

        validateDomainAllowlist(host);
        validateDnsAndIpSafety(host);

        return uri;
    }

    private void validateDomainAllowlist(String host) {
        Set<String> allowed = properties.allowedDomains();
        if (allowed == null || allowed.isEmpty()) {
            throw new UrlSafetyException("No allowed domains configured in INGESTION_ALLOWED_DOMAINS (fail-closed)");
        }

        boolean isAllowed = false;
        for (String domain : allowed) {
            if (domain == null || domain.isBlank()) {
                continue;
            }
            String normalizedDomain = domain.trim().toLowerCase(Locale.ROOT);
            if (host.equals(normalizedDomain) || host.endsWith("." + normalizedDomain)) {
                isAllowed = true;
                break;
            }
        }

        if (!isAllowed) {
            throw new UrlSafetyException("Host '" + host + "' is not in the allowed domains list: " + allowed);
        }
    }

    private void validateDnsAndIpSafety(String host) {
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException e) {
            throw new UrlSafetyException("Failed to resolve DNS for host: " + host, e);
        }

        if (addresses == null || addresses.length == 0) {
            throw new UrlSafetyException("No IP addresses resolved for host: " + host);
        }

        for (InetAddress address : addresses) {
            checkIpAddressSafety(address, host);
        }
    }

    private void checkIpAddressSafety(InetAddress address, String host) {
        if (address.isLoopbackAddress() || address.isAnyLocalAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            throw new UrlSafetyException("Blocked internal/private IP address (" + address.getHostAddress() + ") for host: " + host);
        }

        byte[] rawIp = address.getAddress();

        if (address instanceof Inet4Address) {
            int firstOctet = rawIp[0] & 0xFF;
            int secondOctet = rawIp[1] & 0xFF;

            // 0.0.0.0/8 (Current network)
            if (firstOctet == 0) {
                throw new UrlSafetyException("Blocked 0.0.0.0/8 address for host: " + host);
            }

            // 127.0.0.0/8 (Loopback)
            if (firstOctet == 127) {
                throw new UrlSafetyException("Blocked loopback 127.0.0.0/8 address for host: " + host);
            }

            // 10.0.0.0/8 (Private network)
            if (firstOctet == 10) {
                throw new UrlSafetyException("Blocked private network 10.0.0.0/8 for host: " + host);
            }

            // 172.16.0.0/12 (Private network)
            if (firstOctet == 172 && secondOctet >= 16 && secondOctet <= 31) {
                throw new UrlSafetyException("Blocked private network 172.16.0.0/12 for host: " + host);
            }

            // 192.168.0.0/16 (Private network)
            if (firstOctet == 192 && secondOctet == 168) {
                throw new UrlSafetyException("Blocked private network 192.168.0.0/16 for host: " + host);
            }

            // 169.254.0.0/16 (Link-local / Cloud metadata: 169.254.169.254)
            if (firstOctet == 169 && secondOctet == 254) {
                throw new UrlSafetyException("Blocked link-local/cloud metadata 169.254.0.0/16 for host: " + host);
            }

            // 100.64.0.0/10 (CGNAT / Shared address space)
            if (firstOctet == 100 && secondOctet >= 64 && secondOctet <= 127) {
                throw new UrlSafetyException("Blocked CGNAT address 100.64.0.0/10 for host: " + host);
            }
        } else if (address instanceof Inet6Address) {
            String ipStr = address.getHostAddress().toLowerCase(Locale.ROOT);
            if (ipStr.startsWith("fc") || ipStr.startsWith("fd") || ipStr.startsWith("fe80") || ipStr.equals("::1") || ipStr.equals("0:0:0:0:0:0:0:1") || ipStr.contains("::ffff:127.") || ipStr.contains("::ffff:10.") || ipStr.contains("::ffff:192.168.")) {
                throw new UrlSafetyException("Blocked internal IPv6 / IPv4-mapped address (" + ipStr + ") for host: " + host);
            }
        }
    }
}
