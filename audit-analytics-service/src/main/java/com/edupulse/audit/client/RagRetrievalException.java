package com.edupulse.audit.client;

/**
 * Retrieval from {@code rag-query-service} failed. The message never contains the token, the service key or the
 * response body.
 */
public class RagRetrievalException extends RuntimeException {

    public enum Reason {
        /** The user's token was rejected (missing, expired, malformed). */
        INVALID_TOKEN,
        /** The token is valid but lacks the required role or claims. */
        INSUFFICIENT_SCOPE,
        /** This service has no key, or RAG rejected its key: a deployment problem, not the user's. */
        NOT_CONFIGURED,
        /** The request was rejected as malformed. */
        BAD_REQUEST,
        /** RAG is unreachable, timed out, failed, or returned unusable data. */
        UNAVAILABLE
    }

    private final Reason reason;

    public RagRetrievalException(Reason reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public RagRetrievalException(Reason reason, String message) {
        this(reason, message, null);
    }

    public Reason reason() {
        return reason;
    }
}
