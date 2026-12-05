package com.edupulse.rag.preretrieval;

import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

@Component
public class SafeMetadataFilter {
    private static final Set<String> ALLOWED_FIELDS =
            Set.of("doc_id", "source", "version", "page", "is_latest", "valid_from");
    private static final int MAX_STRING_LENGTH = 256;
    private static final int MAX_GROUP_CLAUSES = 8;

    public Filter validate(JsonNode filters) {
        if (filters == null || filters.isNull()) {
            return new Conjunction(null, null, null, null, null, null);
        }
        if (!filters.isObject()) {
            throw new IllegalArgumentException("filters must be a JSON object.");
        }
        JsonNode and = filters.get("and");
        JsonNode or = filters.get("or");
        if (and == null && or == null) {
            return readConjunction(filters);
        }
        if (filters.size() != 1) {
            throw new IllegalArgumentException("filters must contain exactly one logical operator without sibling fields.");
        }
        return and != null ? readGroup(LogicalOperator.AND, and) : readGroup(LogicalOperator.OR, or);
    }

    private static Group readGroup(LogicalOperator operator, JsonNode clauses) {
        if (!clauses.isArray() || clauses.size() < 2 || clauses.size() > MAX_GROUP_CLAUSES) {
            throw new IllegalArgumentException("A logical group must contain 2 to 8 clauses.");
        }
        List<Conjunction> conditions = new ArrayList<>();
        for (JsonNode clause : clauses) {
            if (!clause.isObject() || clause.isEmpty() || clause.get("and") != null || clause.get("or") != null) {
                throw new IllegalArgumentException("Each logical clause must be a non-empty flat filter object.");
            }
            conditions.add(readConjunction(clause));
        }
        return new Group(operator, conditions);
    }

    private static Conjunction readConjunction(JsonNode filters) {
        if (filters.size() > ALLOWED_FIELDS.size()) {
            throw new IllegalArgumentException("filters may contain at most 6 fields.");
        }
        for (String field : filters.propertyNames()) {
            if (!ALLOWED_FIELDS.contains(field)) {
                throw new IllegalArgumentException(
                        "Unknown filter field. Allowed fields are doc_id, source, version, page, is_latest, valid_from.");
            }
        }
        return new Conjunction(
                readString(filters, "doc_id"), readString(filters, "source"), readString(filters, "version"),
                readPage(filters.get("page")), readLatest(filters.get("is_latest")), readTimestamp(filters));
    }

    private static String readString(JsonNode filters, String field) {
        JsonNode value = filters.get(field);
        if (value == null) {
            return null;
        }
        if (!value.isString()) {
            throw new IllegalArgumentException(field + " must be a string.");
        }
        String text = value.asString();
        if (text.length() > MAX_STRING_LENGTH) {
            throw new IllegalArgumentException(field + " must be at most 256 UTF-16 code units.");
        }
        if (text.codePoints().allMatch(cp -> Character.isWhitespace(cp) || Character.isSpaceChar(cp))) {
            throw new IllegalArgumentException(field + " must not be blank.");
        }
        return text;
    }

    private static Integer readPage(JsonNode value) {
        if (value == null) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToInt() || value.asInt() < 1) {
            throw new IllegalArgumentException("page must be an integer from 1 to 2147483647.");
        }
        return value.asInt();
    }

    private static Boolean readLatest(JsonNode value) {
        if (value == null) {
            return null;
        }
        if (!value.isBoolean()) {
            throw new IllegalArgumentException("is_latest must be a boolean.");
        }
        return value.asBoolean();
    }

    private static OffsetDateTime readTimestamp(JsonNode filters) {
        String timestamp = readString(filters, "valid_from");
        if (timestamp == null) {
            return null;
        }
        try {
            return OffsetDateTime.parse(timestamp);
        } catch (DateTimeParseException ex) {
            throw new IllegalArgumentException("valid_from must be an ISO-8601 timestamp with a UTC offset.");
        }
    }

    public sealed interface Filter permits Conjunction, Group {
        Map<String, Object> publicFilters();
    }

    public enum LogicalOperator { AND, OR }

    public record Group(LogicalOperator operator, List<Conjunction> clauses) implements Filter {
        public Group {
            clauses = List.copyOf(clauses);
            if (operator == null || clauses.size() < 2 || clauses.size() > MAX_GROUP_CLAUSES
                    || clauses.stream().anyMatch(clause -> clause.publicFilters().isEmpty())) {
                throw new IllegalArgumentException("A logical group requires an operator and 2 to 8 non-empty clauses.");
            }
        }

        @Override
        public Map<String, Object> publicFilters() {
            return Map.of(operator == LogicalOperator.AND ? "and" : "or",
                    clauses.stream().map(Conjunction::publicFilters).toList());
        }
    }

    /** All supplied fields are equality conditions combined with AND. */
    public record Conjunction(String docId, String source, String version, Integer page,
                              Boolean isLatest, OffsetDateTime validFrom) implements Filter {
        @Override
        public Map<String, Object> publicFilters() {
            Map<String, Object> filters = new HashMap<>();
            putIfPresent(filters, "doc_id", docId);
            putIfPresent(filters, "source", source);
            putIfPresent(filters, "version", version);
            putIfPresent(filters, "page", page);
            putIfPresent(filters, "is_latest", isLatest);
            putIfPresent(filters, "valid_from", validFrom == null ? null : validFrom.toString());
            return Map.copyOf(filters);
        }

        private static void putIfPresent(Map<String, Object> filters, String field, Object value) {
            if (value != null) {
                filters.put(field, value);
            }
        }
    }
}
