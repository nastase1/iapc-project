package com.edupulse.audit.gap;

import com.edupulse.audit.audit.AuditEventRequest;
import com.edupulse.audit.audit.AuditService;
import com.edupulse.audit.client.RagCandidate;
import com.edupulse.audit.client.RagQueryClient;
import com.edupulse.audit.client.RagRetrieval;
import com.edupulse.audit.client.RagRetrievalException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;

/**
 * Workflow agentic: reglementare -> bucati -> (RAG politici existente -> evaluare LLM) per bucata -> raport.
 * <p>
 * Analiza ruleaza asincron: {@link #submit} creeaza raportul in stare PENDING si il intoarce imediat,
 * iar progresul (PENDING -> RUNNING -> COMPLETED/PARTIAL/FAILED) se citeste prin GET /reports/{id}.
 * Un chunk care esueaza nu opreste analiza: devine NOT_ASSESSED (nu il declaram nici conform, nici gap).
 */
@Service
public class GapAnalysisService {

    private static final Logger log = LoggerFactory.getLogger(GapAnalysisService.class);
    private static final int MAX_QUERY_CHARS = 1000;
    /** Evidence passages handed to the assessor per requirement, and the cap on each passage. */
    static final int CONTEXT_PASSAGES = 5;
    static final int MAX_PASSAGE_CHARS = 1200;
    static final String TOKEN_REJECTED = "the session token was rejected";

    private final RagQueryClient ragClient;
    private final GapAssessor assessor;
    private final AuditService auditService;
    private final GapReportRepository repository;
    private final GapAnalysisProperties props;
    private final Executor executor;

    public GapAnalysisService(RagQueryClient ragClient, GapAssessor assessor, AuditService auditService,
                              GapReportRepository repository, GapAnalysisProperties props,
                              @Qualifier("gapAnalysisExecutor") Executor executor) {
        this.ragClient = ragClient;
        this.assessor = assessor;
        this.auditService = auditService;
        this.repository = repository;
        this.props = props;
        this.executor = executor;
    }

    /** Joburile ramase neterminate la o oprire anterioara nu mai pot continua: le marcam FAILED. */
    @EventListener(ApplicationReadyEvent.class)
    void failStaleJobs() {
        int n = repository.failStale();
        if (n > 0) log.warn("marked {} unfinished gap analyses from a previous run as FAILED", n);
    }

    /**
     * @param jwt tokenul brut al utilizatorului; ramane doar in memorie (nu se salveaza, nu se logheaza) si
     *            autorizeaza apelurile de retrieval ale jobului cu drepturile utilizatorului
     * @throws IllegalArgumentException    daca textul depaseste limita de dimensiune
     * @throws AnalysisQueueFullException  daca pool-ul si coada sunt pline
     */
    public GapReport submit(String tenantId, String userId, String jwt, String framework, String regulationText) {
        if (regulationText.length() > props.maxInputChars()) {
            throw new IllegalArgumentException("regulationText exceeds " + props.maxInputChars() + " characters");
        }
        UUID id = UUID.randomUUID();
        repository.createPending(id, tenantId, framework);
        try {
            executor.execute(() -> process(id, tenantId, userId, jwt, framework, regulationText));
        } catch (RejectedExecutionException e) {
            repository.delete(id);
            log.warn("gap analysis rejected, queue full tenant={}", tenantId);
            throw new AnalysisQueueFullException();
        }
        log.info("gap analysis queued report={} tenant={} framework={}", id, tenantId, framework);
        return new GapReport(id, tenantId, framework, "PENDING", 0, 0, 0, Instant.now(), List.of());
    }

    /** Executata pe thread-ul de fundal; nu arunca niciodata, ci marcheaza raportul FAILED. */
    void process(UUID id, String tenantId, String userId, String jwt, String framework, String regulationText) {
        try {
            GapReport report = analyze(id, tenantId, userId, jwt, framework, regulationText);
            repository.complete(report);
            audit(tenantId, userId, "GAP_ANALYSIS_REPORT", framework, null,
                    "report=" + id + " status=" + report.status() + " findings=" + report.findings().size(), null);
            log.info("gap analysis done report={} status={} findings={} failed={}",
                    id, report.status(), report.findings().size(), report.failedChunks());
        } catch (RuntimeException e) {
            log.error("gap analysis crashed report={}", id, e);
            try {
                repository.markFailed(id);
            } catch (RuntimeException inner) {
                log.error("could not mark report {} as FAILED", id, inner);
            }
            audit(tenantId, userId, "GAP_ANALYSIS_ERROR", framework, null, "report=" + id + " crashed", null);
        }
    }

    private GapReport analyze(UUID id, String tenantId, String userId, String jwt, String framework,
                              String regulationText) {
        List<RegulationChunker.Chunk> all = RegulationChunker.chunk(regulationText, props.chunkSize());
        List<RegulationChunker.Chunk> toAnalyze = all.subList(0, Math.min(all.size(), props.maxChunks()));
        repository.markRunning(id, all.size());
        log.info("gap analysis start report={} chunks={} analyzing={}", id, all.size(), toAnalyze.size());

        List<GapFinding> findings = new ArrayList<>();
        int failed = 0;
        int done = 0;
        // an expired or rejected token cannot recover during the job: stop calling rag-query-service with it
        boolean tokenRejected = false;
        for (RegulationChunker.Chunk chunk : toAnalyze) {
            GapFinding finding = tokenRejected
                    ? notAssessed(chunk, "Existing policies could not be queried: " + TOKEN_REJECTED)
                    : analyzeChunk(tenantId, userId, jwt, chunk);
            if (finding != null && finding.finding() != null && finding.finding().contains(TOKEN_REJECTED)) {
                tokenRejected = true;
            }
            if (finding != null) {
                findings.add(finding);
                if (GapFinding.NOT_ASSESSED.equals(finding.status())) failed++;
            }
            done++;
            updateProgress(id, done, failed);
        }

        boolean complete = failed == 0 && toAnalyze.size() == all.size();
        return new GapReport(id, tenantId, framework, complete ? "COMPLETED" : "PARTIAL",
                all.size(), toAnalyze.size(), failed, Instant.now(), findings);
    }

    private void updateProgress(UUID id, int done, int failed) {
        try {
            repository.updateProgress(id, done, failed);
        } catch (RuntimeException e) {
            log.warn("progress update failed report={}", id, e);
        }
    }

    /** @return null daca cerinta este conforma (nu apare in raport) */
    private GapFinding analyzeChunk(String tenantId, String userId, String jwt, RegulationChunker.Chunk chunk) {
        String query = chunk.text().length() > MAX_QUERY_CHARS
                ? chunk.text().substring(0, MAX_QUERY_CHARS) : chunk.text();

        String context;
        Long ragLatency;
        long start = System.nanoTime();
        try {
            context = formatContext(ragClient.retrieve(query, jwt));
            ragLatency = (System.nanoTime() - start) / 1_000_000;
        } catch (RagRetrievalException e) {
            log.warn("retrieval failed for chunk {}: {}", chunk.index(), e.reason());
            audit(tenantId, userId, "GAP_ANALYSIS_ERROR", chunk.text(), null, "retrieval failed: " + e.reason(), null);
            String why = e.reason() == RagRetrievalException.Reason.INVALID_TOKEN
                    ? TOKEN_REJECTED : e.reason().name();
            return notAssessed(chunk, "Existing policies could not be queried: " + why);
        } catch (RuntimeException e) {
            log.warn("rag query failed for chunk {}: {}", chunk.index(), e.toString());
            audit(tenantId, userId, "GAP_ANALYSIS_ERROR", chunk.text(), null, "rag query failed", null);
            return notAssessed(chunk, "Existing policies could not be queried: " + e.getClass().getSimpleName());
        }

        try {
            Assessment a = assessor.assess(chunk.text(), context);
            audit(tenantId, userId, "GAP_ANALYSIS_CHUNK", chunk.text(), context,
                    (a.compliant() ? "COMPLIANT: " : "GAP: ") + a.finding(), ragLatency);
            return a.compliant() ? null
                    : new GapFinding(chunk.section(), chunk.text(), GapFinding.GAP, a.severity(),
                    a.finding(), a.evidence());
        } catch (RuntimeException e) {
            log.warn("assessment failed for chunk {}: {}", chunk.index(), e.toString());
            audit(tenantId, userId, "GAP_ANALYSIS_ERROR", chunk.text(), context, "assessment failed", ragLatency);
            return notAssessed(chunk, "Automatic assessment failed: " + e.getClass().getSimpleName());
        }
    }

    private static GapFinding notAssessed(RegulationChunker.Chunk chunk, String reason) {
        return new GapFinding(chunk.section(), chunk.text(), GapFinding.NOT_ASSESSED, null, reason, null);
    }

    /**
     * Transforma candidatii de retrieval (cei mai relevanti {@value #CONTEXT_PASSAGES}) in text de context pentru
     * LLM, fiecare pasaj cu sursa si pagina; nu exista un raspuns generat intermediar.
     */
    static String formatContext(RagRetrieval retrieval) {
        if (retrieval == null) return "";
        StringBuilder sb = new StringBuilder();
        retrieval.candidates().stream().filter(RagCandidate::isUsable).limit(CONTEXT_PASSAGES).forEach(c -> {
            String text = c.text().length() > MAX_PASSAGE_CHARS ? c.text().substring(0, MAX_PASSAGE_CHARS) : c.text();
            sb.append('[').append(c.source());
            if (c.page() != null) sb.append(", p.").append(c.page());
            sb.append("] ").append(text.strip()).append('\n');
        });
        return sb.toString().strip();
    }

    /** O eroare de audit nu trebuie sa opreasca analiza; este logata cu severitate ERROR. */
    private void audit(String tenantId, String userId, String type, String query, String context,
                       String answer, Long latency) {
        try {
            auditService.record(tenantId, new AuditEventRequest(type, userId, query, context, answer, latency));
        } catch (RuntimeException e) {
            log.error("audit write failed type={} tenant={}", type, tenantId, e);
        }
    }
}
