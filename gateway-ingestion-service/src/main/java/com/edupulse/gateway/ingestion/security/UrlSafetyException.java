package com.edupulse.gateway.ingestion.security;

public class UrlSafetyException extends RuntimeException {
    public UrlSafetyException(String message) {
        super(message);
    }

    public UrlSafetyException(String message, Throwable cause) {
        super(message, cause);
    }
}
