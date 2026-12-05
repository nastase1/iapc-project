package com.edupulse.audit.postretrieval;

import java.util.Objects;
import java.util.Set;

/**
 * The data a caller may read: its tenant, organizational unit and permitted access levels. Every read of stored
 * chunks (neighbor lookup) is restricted to this scope, the same way {@code rag-query-service} restricts its search,
 * so stitching can never add text that the search itself would not have returned.
 * <p>
 * For a user token the scope is derived from the verified JWT claims {@code tenant_id} and {@code org_unit}; the
 * access levels mirror {@code RankedChunkRetriever.SecurityContext.verified} in {@code rag-query-service}, which
 * currently grants {@code PUBLIC} only. If that mapping changes there, {@link #USER_ACCESS_LEVELS} must change too.
 */
public record RetrievalScope(String tenantId, String orgUnit, Set<String> accessLevels) {

    /** Access levels granted to an authenticated compliance user (mirrors rag-query-service). */
    public static final Set<String> USER_ACCESS_LEVELS = Set.of("PUBLIC");

    public RetrievalScope {
        if (tenantId == null || tenantId.isBlank()) {
            throw new IllegalArgumentException("A trusted tenant ID is required.");
        }
        if (orgUnit == null || orgUnit.isBlank()) {
            throw new IllegalArgumentException("A trusted organizational unit is required.");
        }
        Objects.requireNonNull(accessLevels, "accessLevels");
        if (accessLevels.isEmpty() || accessLevels.stream().anyMatch(l -> l == null || l.isBlank())) {
            throw new IllegalArgumentException("At least one non-blank access level is required.");
        }
        accessLevels = Set.copyOf(accessLevels);
    }

    /** Scope of an authenticated user, from the verified {@code tenant_id} and {@code org_unit} claims. */
    public static RetrievalScope forUser(String tenantId, String orgUnit) {
        return new RetrievalScope(tenantId, orgUnit, USER_ACCESS_LEVELS);
    }
}
