package com.edupulse.audit.grounding;

import com.edupulse.audit.postretrieval.Passage;

import java.util.List;

/** Renders passages as numbered context blocks, each with a header naming its source, version and page. */
public final class ContextFormatter {

    private ContextFormatter() {
    }

    public static String header(int marker, Passage p) {
        StringBuilder sb = new StringBuilder("[").append(marker).append("] Source: ").append(p.source());
        if (p.version() != null) {
            sb.append(" | Version: ").append(p.version());
        }
        sb.append(" | Page: ").append(p.page() == null ? "n/a" : p.page().toString());
        return sb.toString();
    }

    public static String format(List<Passage> passages) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < passages.size(); i++) {
            sb.append(header(i + 1, passages.get(i))).append('\n')
                    .append(passages.get(i).text()).append("\n\n");
        }
        return sb.toString().stripTrailing();
    }
}
