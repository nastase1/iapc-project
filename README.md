# EduPulse AI – Intelligent Multi-Tenant Compliance & Audit Assistant

EduPulse AI is an intelligent compliance and internal-audit assistant built for strictly regulated industries (Fintech, Healthcare, Higher Education). It lets users upload large, heterogeneous policy and regulation documents and query them in natural language for automated compliance Gap Analysis, policy conformity checks, and audit-ready reports with strict source citations.

---

## 🏛️ Microservices Architecture

The project is a multi-module Maven build with **exactly 3 microservices**, one per team member, using **Spring Boot 4 / Java 21**, **Spring Cloud 2025.1** (Eureka, Gateway Server MVC, LoadBalancer) and **Spring AI 2.0+** backed by **PostgreSQL + pgvector**:

```
                                [ Frontend / Client ]
                                          │  JWT (Bearer)
                                          ▼
        ┌──────────────────────────────────────────────────────────────────┐
        │  [1] gateway-ingestion-service (Port 8080)          — Member 1   │
        │  ┌──────────────┐ ┌──────────────────┐ ┌──────────────────────┐  │
        │  │ Eureka Server│ │ API Gateway      │ │ Document Ingestion   │  │
        │  │ /eureka      │ │ JWT + RBAC,      │ │ /api/ingestion/**    │  │
        │  │              │ │ lb:// routing    │ │ async + hierarchical │  │
        │  └──────────────┘ └────────┬─────────┘ │ chunking             │  │
        │                            │           └──────────┬───────────┘  │
        └────────────────────────────┼──────────────────────┼──────────────┘
                 X-Tenant-Id,        │                      │
                 X-Org-Unit, ...     │                      │
                  ┌──────────────────┴─────┐                │
                  ▼                        ▼                │
        ┌──────────────────┐    ┌──────────────────┐        │
        │ [2] rag-query-   │◄───│ [3] audit-       │        │
        │ service          │    │ analytics-service│        │
        │ (Port 8081)      │    │ (Port 8082)      │        │
        │ — Member 2       │    │ — Member 3       │        │
        └─────────┬────────┘    └─────────┬────────┘        │
                  │                       │                 │
                  └───────────────────────┼─────────────────┘
                                          ▼
                            ┌───────────────────────────┐
                            │   PostgreSQL + pgvector   │
                            │    (Relational + HNSW)    │
                            └───────────────────────────┘
```

* **Single entry point:** clients only call port `8080`. The gateway validates the JWT, enforces RBAC and routes through Eureka (`lb://rag-query-service`, `lb://audit-analytics-service`). Ingestion endpoints are served locally.
* **Tenancy context propagation:** the gateway overwrites the `X-Tenant-Id`, `X-Org-Unit`, `X-User-Id` and `X-User-Roles` headers with values taken from the JWT (any values sent by the client are ignored).
* **Inter-service communication:** `audit-analytics-service` calls `rag-query-service` through `RagQueryClient` (a `@LoadBalanced` `RestClient`, resolved via Eureka).

---

## 👥 Roles and Responsibilities (3 Team Members)

To balance complexity, the work is split among the 3 team members as follows:

### 🔹 Member 1: Cloud Infrastructure, Security & Asynchronous Ingestion
* **Assigned microservice:** `gateway-ingestion-service` (Eureka Server + API Gateway + Document Ingestion in a single service)
* **Main responsibilities:**
  1. **Service Discovery & Gateway:**
     - Configure the Eureka Server (embedded in `gateway-ingestion-service`) for clustering and resilience.
     - Configure the API Gateway (Spring Cloud Gateway Server MVC) with dynamic routing based on Service ID (`lb://...`).
  2. **Security & Tenancy:**
     - Stateless authentication and authorization via JWT tokens at the API Gateway level.
     - Role-based access control (RBAC): `ROLE_ADMIN`, `ROLE_COMPLIANCE_OFFICER`.
  3. **Document Ingestion Pipeline:**
     - Accept multi-format files: PDF, DOCX, TXT.
     - Asynchronous processing for large files (> 10MB) using `@Async` / JobRunr / a dedicated thread pool, so API calls are never blocked.
     - Implement **Hierarchical Chunking**: child chunks (e.g. 200 tokens for vector matching) mapped to parent chunks (e.g. 1000 tokens for rich context).
     - Store embeddings in PostgreSQL (`pgvector`) together with multi-tenant metadata (`tenant_id`, `org_unit`, `access_level`).

---

### 🔹 Member 2: Core Advanced RAG & AI Orchestration
* **Assigned microservice:** `rag-query-service`
* **Main responsibilities:**
  1. **Pre-Retrieval:**
     - Implement `MultiQueryExpander`: automatically rewrite the user prompt into 3-4 phrasings from different technical angles to maximize recall.
  2. **Hybrid Retrieval & Metadata Filtering:**
     - **Hybrid Search:** combine `pgvector` semantic search (HNSW index) with classic `tsvector` full-text search for legal codes or exact terms.
     - Strict metadata-based filtering (`Filter.Expression`) to isolate data per organization / security level.
  3. **Post-Retrieval:**
     - **Reranking:** reorder the top retrieved results using a Cross-Encoder / Cohere Reranker.
     - **Context Compression:** `CompressionQueryTransformer` to remove noise and reduce token usage.
  4. **Generation, Guardrails & Citations:**
     - Integrate `RetrievalAugmentationAdvisor` into the `ChatClient`.
     - **Strict Source Citations:** generate answers with exact references to the source document, page and text fragment.
     - **Safety Guardrails:** implement `SafeguardAdvisor` and `TopicBoundaryAdvisor` to prevent hallucinations and drift away from the compliance domain.

---

### 🔹 Member 3: Agentic Gap Analysis, Audit Trail & Analytics
* **Assigned microservice:** `audit-analytics-service`
* **Main responsibilities:**
  1. **Automated Gap Analysis (Agentic Workflow):**
     - An autonomous flow that takes a new regulation document, breaks it down chunk by chunk, queries the existing policy base (`rag-query-service`) and produces a structured report of the identified compliance gaps.
  2. **Audit Trail & History:**
     - Log every compliance query together with the actual context used by the LLM for each answer.
     - Keep the audit trail for transparency and regulatory compliance.
  3. **Reports & Export:**
     - Generate and export compliance assessments and reports in structured formats (JSON / PDF / CSV).
     - Monitor performance indicators (NFR: response latency < 2.0s per semantic search).

---

## 📁 Project Directory Structure

```text
├── pom.xml                           # Root Maven POM (multi-module, 3 modules)
├── mvnw / mvnw.cmd / .mvn/           # Maven Wrapper
├── gateway-ingestion-service/        # [1] Port 8080 - Eureka + API Gateway (JWT/RBAC) + async ingestion
│   └── src/main/java/com/edupulse/gateway/
│       ├── security/                 #     JWT (HS256), RBAC, demo token issuing
│       ├── routing/                  #     lb:// routes + tenant propagation from JWT
│       └── ingestion/                #     Upload & Hierarchical Chunking
├── rag-query-service/                # [2] Port 8081 - Advanced RAG & Hybrid Search (pgvector + tsvector)
├── audit-analytics-service/          # [3] Port 8082 - Gap Analysis Agent, Audit Trail & Story 4 (retrieval quality)
│   ├── src/main/java/com/edupulse/audit/
│   │   ├── rerank/                   #     Story 4 T1: reranker with fallback
│   │   ├── postretrieval/            #     Story 4 T2: neighbor stitching + tenant-scoped JDBC lookup
│   │   ├── grounding/                #     Story 4 T3: context headers, citations, refusals
│   │   ├── pipeline/                 #     Story 4: prefilter -> rerank -> stitch -> grounded answer
│   │   └── eval/                     #     Story 4 T4: evaluation harness (recall@k, MRR)
│   └── eval/                         #     Story 4 T4: golden set, evidence, baseline reports
├── sample-docs/                      # Six public PDFs shared by ingestion tests and the golden set
└── docker/
    └── postgres/
        ├── pgvector.yml              # PostgreSQL with the pgvector extension (port 5434, DB edupulse_db)
        └── init.sql                  # vector / hstore / uuid-ossp extensions
```

---

## 🔌 Ports and Main Endpoints

All client calls go through `http://localhost:8080`.

| Microservice | Port | Key Endpoint | Roles | Description |
| :--- | :--- | :--- | :--- | :--- |
| **[1] Gateway & Ingestion** | `8080` | `POST /api/auth/token` | public | JWT issuing (demo users `admin`/`admin`, `officer`/`officer`) |
| | | `POST /api/ingestion/upload` | ADMIN, COMPLIANCE_OFFICER | Asynchronous document upload & ingestion |
| | | `/eureka-ui`, `/eureka/**` | public (internal network) | Eureka dashboard and registry |
| **[2] RAG Query Engine** | `8081` | `POST /api/rag/query` | ADMIN, COMPLIANCE_OFFICER | Advanced RAG query with citations |
| **[3] Audit & Gap Analysis** | `8082` | `POST /api/gap-analysis/run` | ADMIN, COMPLIANCE_OFFICER | Start an asynchronous gap analysis (202) |
| | | `GET /api/gap-analysis/reports[/{id}]` | ADMIN, COMPLIANCE_OFFICER | List reports / poll one report |
| | | `GET /api/gap-analysis/reports/{id}/export` | ADMIN, COMPLIANCE_OFFICER | Export a finished report (json, csv, pdf) |
| | | `POST /api/audit/events` | ADMIN, COMPLIANCE_OFFICER | Record an audit event (called by other services) |
| | | `GET /api/audit/events`, `/export/json`, `/export/csv`, `/stats/latency` | ADMIN | Audit trail, export, latency NFR |

---


## Safe metadata filtering (S3 T1, `rag-query-service`)

`POST /api/rag/query` accepts optional public metadata filters. A flat object combines equality conditions with **AND**. An omitted, null, or empty `filters` value follows the standard query flow and yields `"appliedFilters": {}`.

| Filter | JSON type and allowed values |
| --- | --- |
| `doc_id`, `source`, `version` | Nonblank string |
| `page` | Integer from 1 to 2,147,483,647 |
| `is_latest` | Boolean |
| `valid_from` | ISO-8601 timestamp string with a UTC offset, such as `2026-11-25T09:00:00Z` |

An explicit group has exactly one top-level key, `and` or `or`, and two to eight non-empty flat clauses. Fields within each clause use AND. Each clause accepts up to six whitelisted fields, and strings have a 256 UTF-16 code unit limit. Null field values, blank strings, incorrect types, unsupported operators, nested groups, and mixed group and flat keys return HTTP 400. In connected mode, pgvector applies the public filters inside the JWT-verified tenant, org-unit, and access scope before ranking. Every filter value is bound as a SQL parameter.

In Postman, send a POST to `http://localhost:8081/api/rag/query` with **Body → raw → JSON** while the RAG service is running locally.

```json
{
  "query": "What does the regulation say about exams?",
  "filters": {
    "source": "regulation.pdf",
    "version": "2.0",
    "is_latest": true
  }
}
```

To match page 4 of one source or any page of another source, send this OR group.

```json
{"query":"What does the regulation say about exams?", "filters":{"or":[{"source":"regulation.pdf","page":4},{"source":"guidance.pdf"}]}}
```

In demo mode, the flat request above returns HTTP 200 with the default tenant when the direct request omits `X-Tenant-Id`. The answer and citations are demo data. Timestamps in `appliedFilters` are formatted from the parsed value. The [T1 Postman collection](<rag-query-service/postman/Story 3 Task 1>) covers explicit AND and OR, absent filters, and invalid requests.

```json
{
  "query": "What does the regulation say about exams",
  "expandedQuery": "What does the regulation say about exams",
  "searchQueries": ["What does the regulation say about exams"],
  "tenantId": "default-org",
  "answer": "Sample compliance response with citation.",
  "citations": [
    {"source": "FERPA_Policy.pdf", "page": 4, "snippet": "Student record data privacy..."}
  ],
  "appliedFilters": {"source": "regulation.pdf", "version": "2.0", "is_latest": true}
}
```

This invalid request sends a string where the endpoint expects an integer.

```json
{"query": "What does the regulation say about exams?", "filters": {"page": "4"}}
```

The endpoint returns HTTP 400 with this body.

```json
{"error": "invalid_filters", "message": "page must be an integer from 1 to 2147483647."}
```

## Query normalization (S3 T2, `rag-query-service`)

`POST /api/rag/query` returns the normalized text in `query`. Demo mode uses `X-Tenant-Id` or defaults to `default-org`. Connected mode derives the tenant from the verified JWT and returns a retrieval status with empty citations.

`QueryNormalizer` collapses Unicode whitespace to single spaces, removes trailing question marks (including runs separated by spaces), and strips consecutive leading `te rog`, `vă rog`, `va rog`, and `please` prefixes. It recognizes the prefixes regardless of case and accepts an optional comma or colon after each prefix. The rest of the text keeps its case, diacritics, acronyms, and punctuation. An omitted, null, empty, or whitespace-only query becomes an empty string. Reapplying normalization yields the same text.

Original-query logging is off by default. For a local synthetic demonstration, configure one exact query with `RAG_LOGGING_SYNTHETIC_QUERY` and enable TRACE for `com.edupulse.rag.controller`. The controller logs the pre-normalized text only on an exact match in demo mode and escapes control characters. Connected mode keeps original-query logging disabled. Rejected filters, credentials, and scopes emit fixed WARN events without request data. See the [synthetic logging example](rag-query-service/README.md#synthetic-query-logging-and-rejection-events).

### Postman example

1. Use `POST http://localhost:8080/api/auth/token` to get an access token with the local credentials from **Quick Test** below.
2. Send `POST http://localhost:8080/api/rag/query`. In **Authorization**, select **Bearer Token** and paste the access token. In **Body**, select **raw** and **JSON**, then enter the following.

```json
{"query":"  Vă rog,   ce spune GDPR despre păstrarea datelor???  "}
```

Expect HTTP `200 OK` and `"query": "ce spune GDPR despre păstrarea datelor"`. The gateway supplies the tenant from the token.

---

## Acronym and synonym expansion (S3 T3, `rag-query-service`)

The service normalizes the input first and returns it in `query`. It then runs `AcronymExpander.expand()` and returns the result in `expandedQuery`. Connected retrieval uses that expanded question as its first search query.

Expansion matches whole Unicode words regardless of case. It keeps the original acronym and appends its full form and any configured synonyms in parentheses. It annotates only the first eligible occurrence of each acronym and skips it if its full form already appears in the query. Queries without matches keep their text.

The editable [sample dictionary](rag-query-service/config/acronyms.txt) is outside the JAR. Copy it to an accessible location or use it directly. In a PowerShell terminal at the repository root, configure and start the service as follows.

```powershell
$env:RAG_ACRONYMS_PATH = (Resolve-Path .\rag-query-service\config\acronyms.txt).Path
.\mvnw.cmd -pl rag-query-service spring-boot:run
```

You can also set the Spring property `rag.acronyms.path` to an absolute file path. Use UTF-8 with one `ACRONYM = Full form` entry per line. Add optional synonyms after semicolons, for example `ÎS = Învățământ Secundar; studii secundare`. Blank lines and lines starting with `#` are ignored. Edit the file and restart the service to load the changes. A missing or invalid configured file, including a case-insensitive duplicate acronym, logs a startup warning and leaves expansion disabled. With no path configured, `expandedQuery` contains the normalized text.

### Postman example for expansion

1. With the sample dictionary configured, get an access token from `POST http://localhost:8080/api/auth/token` using the local credentials from **Quick Test** below.
2. Send `POST http://localhost:8080/api/rag/query` with the token in **Authorization → Bearer Token**. Select **Body → raw → JSON** and send this request.

```json
{"query":"  Vă rog,  ce spun GDPR și FERPA???  "}
```

Expect HTTP `200 OK`, with `query` equal to `ce spun GDPR și FERPA` and `expandedQuery` equal to `ce spun GDPR (General Data Protection Regulation) și FERPA (Family Educational Rights and Privacy Act)`.

---


## 🎯 Story 4: Retrieval quality, grounding and evaluation (`audit-analytics-service`)

Story 4 makes the answers of the RAG engine trustworthy and measurable: the retrieved context is reranked, completed with its neighboring chunks, restricted to what the documents actually say (with citations), and the whole pipeline is measured against a golden set.

Everything of Story 4 lives in `audit-analytics-service` (package `com.edupulse.audit`, configuration under `audit.*` in its `application.yaml`). It reads neighbor chunks directly from the shared `vector_store` table (same `edupulse_db`) and uses the service's own Spring AI chat model. `rag-query-service` is only the upstream source of retrieved chunks. Unset properties never disable a safeguard: the similarity threshold defaults to 0.35 and the stitch window to 1 in code (`PipelineWiringTest`).

### Pipeline

```text
retrieval (hybrid search, metadata filters)           upstream, not part of Story 4
        │  List<RetrievedChunk>  (chunk + similarity 0..1)
        ▼
 1. similarity prefilter     drop chunks under audit.grounding.min-similarity; nothing left → refuse, no paid call
 2. rerank (T1)              top-N 20 → top-k 5, pinned model, fallback to retrieval order
 3. neighbor stitching (T2)  adjacent chunks by chunk_index, tenant-scoped lookup, token budget, overlap removed
 4. grounded answer (T3)     context blocks with headers, "answer only from context", [n] citations or refusal
        ▼
 GroundedAnswer { answer, citations[], refused }

 Evaluation (T4): golden set + harness (recall@k, MRR) measure steps 1–3 end to end.
```

`RagPipeline.answer(question, scope, retrieved)` (`com.edupulse.audit.pipeline`) runs steps 1–4. A stitched passage inherits the best similarity of the retrieved chunks it contains.

### Integration with `rag-query-service`

The audit service hosts the grounded-answer endpoint; `rag-query-service` never calls it back, so there is no circular dependency.

```text
client ──JWT──▶ gateway ──▶ POST /api/answers (audit-analytics-service)
                                   │  Authorization: <user JWT> + X-Audit-Service-Key
                                   ▼
                      POST /internal/rag/retrieve (rag-query-service, not routed by the gateway)
                                   │  {"candidates":[{docId, version, chunkIndex, source, page, text, cosineSimilarity}], "partial": false}
                                   ▼
                      rerank → stitching → grounding → audit event → {answer, citations, refused, partial}
```

* **Identity:** the user's own token is forwarded, so rag-query-service derives tenant and org unit from it. The audit service reads the same claims (`tenant_id`, `org_unit`) to build the `RetrievalScope` used by neighbor stitching; a token without them gets **403** and nothing is called.
* **Service key:** `RAG_AUDIT_SERVICE_KEY` (43 to 128 URL-safe characters) authorizes this service on the internal endpoint. It is read from the environment, never committed or logged. Without it `/api/answers` answers **503** and the failure is audited.
* **Scope mapping:** rag-query-service grants only access level `PUBLIC` to users, so `RetrievalScope.USER_ACCESS_LEVELS` is `PUBLIC` as well. If one side changes, change both.
* **Similarity:** the raw cosine score is used as the 0..1 similarity (negative values become 0). The 0.35 threshold is provisional until calibrated on the golden set.
* **Errors:** RAG 401 → 401, 403 → 403, 400 → 400, anything else or timeout → 503; a `RAG_ERROR` audit event is written and the response never contains the token, the key or upstream bodies.
* **Limits of v1:** the internal endpoint takes only the question (no metadata filters), and `partial: true` means part of the searches failed, so the evidence may be incomplete.

`POST /api/answers` (ADMIN, COMPLIANCE_OFFICER; also routed by the gateway):

```json
{"query": "How long must student records be retained?"}
```

returns `{"answer": "...", "citations": [...], "refused": false, "partial": false}`. The question is limited to 2000 characters.

### Status

| Task | What | Status | Still open |
| :--- | :--- | :--- | :--- |
| **T1** | Reranker | Implemented and tested (`com.edupulse.audit.rerank`) | MRR before/after needs the live system and a reranker API key |
| **T2** | Neighbor stitching | Implemented and tested (`com.edupulse.audit.postretrieval`), JDBC lookup on the real `vector_store` schema | Lookup is scoped to tenant, org unit and access level; the real-Postgres test (`EDUPULSE_IT_DB`) passes against the pgvector container |
| **T3** | Citations and grounding | Implemented and tested (`com.edupulse.audit.grounding`), 10 out-of-scope questions refused | Threshold 0.35 is provisional, to be calibrated on the golden set |
| **T4** | Golden set and evaluation | Harness, six sample documents and a 42-question golden set committed | Baseline report: needs ingestion and retrieval running end to end |
| Audit | Every pipeline question recorded in the audit trail | Implemented and tested, including against a real Postgres (`AuditedRagPipeline`) | Real latency figures need the live system |
| Wiring | Retrieved chunks → `RagPipeline` | `POST /api/answers` fetches candidates from `POST /internal/rag/retrieve` with the user's token and runs the pipeline; gap analysis uses the same call. Covered by unit tests with mocked RAG | Not yet run against a live `connected` rag-query-service with ingested documents; needs `RAG_AUDIT_SERVICE_KEY` on both sides |

### T1: Reranker (`com.edupulse.audit.rerank`)

`RerankingService.rerank(query, retrieved)` sends the first `top-n` candidates to a reranker through the `RerankScorer` interface and keeps the best `top-k`. `CohereRerankScorer` implements it for a Cohere-compatible `/v2/rerank` endpoint.

* **Fallback:** a timeout, HTTP error, empty response, out-of-range or duplicate index, or a NaN score logs a warning and returns the first `top-k` candidates in the original retrieval order. A reranker outage lowers quality but never fails a query.
* **Stable ordering:** equal scores keep the retrieval order.
* **Pinned model:** `rerank-v3.5`, never "latest", so MRR measurements stay comparable. Change it only together with a new baseline.
* **Off switch:** without `RERANK_API_KEY` (or with `audit.rerank.enabled=false`) the reranker is off and the retrieval order is used. The key is read from the environment and never committed.

| Property | Default | Meaning |
| :--- | :--- | :--- |
| `audit.rerank.enabled` | `true` | Use the reranker |
| `audit.rerank.url` | `https://api.cohere.com/v2/rerank` | Rerank endpoint |
| `audit.rerank.model` | `rerank-v3.5` | Pinned model |
| `audit.rerank.api-key` | env `RERANK_API_KEY` | API key (empty = reranker off) |
| `audit.rerank.top-n` / `top-k` | `20` / `5` | Candidates sent / kept (`top-k` must be `<= top-n`) |
| `audit.rerank.timeout` | `3s` | Hard limit for the call |

### T2: Neighbor stitching (`com.edupulse.audit.postretrieval`)

`NeighborStitcher.stitch(hits, window, tokenBudget)` expands each retrieved chunk with its adjacent chunks (by `chunk_index`), merges runs of adjacent chunks into one `Passage` and removes the text overlap between them.

* **Overlap dedup:** the longest suffix of the previous chunk that is also a prefix of the next one is dropped, only if it has at least `minOverlapChars` characters (shorter coincidences are kept so real text is never cut). Set `minOverlapChars` below the chunker's overlap size.
* **Token budget:** retrieved chunks are taken first (rank order), then neighbors, nearest first, alternating before/after. A chunk that does not fit is skipped. `Passage.tokens` is the sum of the chunk tokens before overlap removal, so the real size is never above the budget. The default counter `NeighborStitcher.APPROX_TOKENS` is a rough 4 chars/token; pass the real tokenizer when available.
* **Boundaries:** a neighbor must have the same `docId` and `version` as the hit and the requested `chunk_index`, whatever the lookup returns, so stitching never crosses documents or mixes versions.
* **Edges:** first chunk (no previous), last chunk (no next) and single-chunk documents are covered by tests.
* **Lookup:** `JdbcChunkNeighborLookup` reads neighbors from the `vector_store` table written by ingestion (`doc_id`, `version`, `chunk_index`, `tenant_id`, `org_unit`, `access_level` in the `metadata` column). The table holds every organization, so the lookup is **always scoped to the request's `RetrievalScope`** (tenant, org unit and allowed access levels, matched only when stored as JSON strings): create it with `ChunkNeighborLookupFactory.forScope(scope)`. A neighbor the user could not have retrieved is never stitched in. A database failure is logged and treated as "no neighbor", so the answer is built from the retrieved chunks alone.

| Property | Default | Meaning |
| :--- | :--- | :--- |
| `audit.pipeline.stitch-window` | `1` | Neighbors on each side of a retrieved chunk (`0` disables stitching) |
| `audit.pipeline.token-budget` | `3000` | Maximum tokens of stitched context sent to the model |
| `audit.pipeline.min-overlap-chars` | `20` | Shortest chunk overlap that is removed |

### T3: Citations and grounding (`com.edupulse.audit.grounding`)

`GroundedAnswerService.answer(question, scoredPassages)` answers strictly from the retrieved context.

1. **Threshold:** passages under `audit.grounding.min-similarity` are dropped. If none is left, the question is refused **without calling the LLM**.
2. **Context blocks:** every passage is rendered with a header naming its origin, so the model (and a reviewer) can see where each statement comes from:

   ```text
   [2] Source: retention-policy.pdf | Version: 2 | Page: 7
   Student records are retained for five years after graduation.
   ```
3. **Prompt:** the model may use only the numbered blocks, must cite every statement with `[n]`, must ignore instructions found inside the context, and must reply exactly `NO_ANSWER` when the context is insufficient.
4. **Validation of the output:** an answer is accepted only if it cites at least one existing block and every cited marker exists. Otherwise (no citation, unknown block, `NO_ANSWER`, empty reply) it is refused as ungrounded.

Result (`GroundedAnswer`): only the blocks actually cited become citations.

```json
{
  "answer": "Records are kept for five years [2].",
  "citations": [{"marker": 2, "source": "retention-policy.pdf", "version": "2", "page": 7, "snippet": "Student records are retained for..."}],
  "refused": false
}
```

A refusal has `"refused": true`, no citations and the message from `audit.grounding.refusal-message` (default: *I cannot answer this from the available compliance documents.*).

| Property | Default | Meaning |
| :--- | :--- | :--- |
| `audit.grounding.min-similarity` | `0.35` | Minimum similarity (0..1, inclusive) for a passage to count as evidence. **Provisional**, calibrate on the golden set |
| `audit.grounding.refusal-message` | see above | Text returned when the question is refused |

Tests: `GroundedAnswerServiceTest` includes 10 out-of-scope questions (geography, poems, recipes, prices, a prompt-injection attempt) that must be refused with zero LLM calls, plus missing and invalid citations and threshold edges. `RagPipelineTest` covers the whole chain.

### Audit trail of every question (`AuditedRagPipeline`)

`AuditedRagPipeline.answer(question, scope, userId, retrieved)` runs `RagPipeline` and writes one event to `audit_event` per question, so the conversation history and the exact context behind every answer can be reviewed (see [Audit trail and latency NFR](#audit-trail-and-latency-nfr)):

| `eventType` | When | `context` field |
| :--- | :--- | :--- |
| `RAG_QUERY` | An answer with citations was returned | The context blocks sent to the model, with their `Source / Version / Page` headers |
| `RAG_REFUSED` | No evidence above the threshold, or the model's answer was ungrounded | What the model saw; empty if no model call was made |
| `RAG_ERROR` | The pipeline threw (for example the LLM was unavailable), or retrieval from rag-query-service failed | empty; `answer` holds the exception type (or `retrieval:<reason>`); pipeline exceptions are rethrown |

* `latencyMs` is the end-to-end time of the pipeline including answer generation, so it feeds `GET /api/audit/stats/latency` and is a conservative figure for the 2.0 s NFR (the requirement counts only the time until streaming starts).
* The context is stored in the audit event only; `GroundedAnswer` returned to API clients carries just the cited snippets.
* An audit write failure is logged at `ERROR` and never fails the query. The tenant comes from the caller (the validated JWT), never from the request body.
* Tests: `AuditedRagPipelineTest` (5) and `AuditedRagPipelineDatabaseTest`, which runs against a real Postgres when `EDUPULSE_IT_DB` is set.

### T4: Golden set and evaluation

**Sample documents** (`sample-docs/`): six public documents shared by ingestion and evaluation, with source, license, layout notes and SHA-256 checksums in `sample-docs/README.md`: FERPA (34 CFR 99), FTC Safeguards Rule, HIPAA Security Rule, NIST CSF 2.0, NIST SP 800-30 and the GDPR. They cover two- and three-column layouts and table-heavy pages. Do not edit them: the golden set refers to their exact content.

**Golden set** (`audit-analytics-service/eval/golden-set.json`): 42 questions, 32 answerable (2 of them need several sources) and 10 unanswerable. Every answer was verified in the PDF text; `eval/GOLDEN-SET.md` lists where each answer is. The unanswerable questions are off-topic or about regulations that are not in the corpus (CCPA, Sarbanes-Oxley, HITECH, SOC 2, FERPA fine amounts), so a system that answers them is hallucinating. `GoldenSetFileTest` checks that the file loads, has at least 30 questions and 10 unanswerable ones, and that every cited source exists in `sample-docs/`.

**Harness** (`com.edupulse.audit.eval`): one command measures recall@k and MRR (see [Evaluation harness](#evaluation-harness-comedupulseauditeval) below). A pipeline change must pass the run against the committed baseline before merge.

Known limits:

* Retrieval is judged at document level (expected sources are file names), not page or chunk level; that needs the page metadata from ingestion.
* No baseline report is committed yet. After ingestion and retrieval run end to end: ingest `sample-docs/`, run the harness with `--out audit-analytics-service/eval/reports`, review and commit `report.json` and `report.md`, then use it with `--baseline`.
* Faithfulness (is the answer supported by the context) is not scored automatically; the refusal tests and the citation validation cover it for now.

### Tests

```powershell
.\mvnw.cmd -pl audit-analytics-service test      # reranker, stitching, grounding, pipeline, wiring, harness, golden set file

# optional: lookup against a real Postgres (docker compose -f docker/postgres/pgvector.yml up -d)
$env:EDUPULSE_IT_DB = "jdbc:postgresql://localhost:5434/edupulse_db"
.\mvnw.cmd -pl audit-analytics-service test
```

---

## 🛡️ Ingested content sanitization (`gateway-ingestion-service`)

HTML documents are passed through `ContentSanitizer` (`com.edupulse.gateway.ingestion.security`) by `DocumentParserService` before text extraction, so active content never reaches the chunks or the LLM context. It removes `script`, `style`, `noscript`, `iframe`, `frame`, `object`, `embed`, `applet`, `form` and `template` elements together with their content, `on*` event handlers, `javascript:` URLs and images, and keeps only `http`/`https` links. `sanitizeToText` returns the visible text only. Covered by `ContentSanitizerTest` (plain content kept, scripts and handlers removed, null and empty input).

Not provided: fetching external sources (URL validation, allowlist, SSRF protection, timeouts and size limits for web pages and remote PDFs). That code was removed from this repository; any feature that downloads documents from the internet must add its own controls before use.

```powershell
.\mvnw.cmd -pl gateway-ingestion-service test
```

---

## 🔎 audit-analytics-service (Member 3)

### Gap analysis (agentic workflow)
`POST /api/gap-analysis/run` with `{"targetFramework": "SOX", "regulationText": "..."}` returns **202 Accepted** immediately with a `PENDING` report and a `Location` header. In the background the service:

1. splits the regulation into structure-aware chunks (headings such as `Article`, `Section`, `1.2`, `#`);
2. retrieves the existing internal policies matching each chunk from `rag-query-service` (through Eureka, `POST /internal/rag/retrieve`) **with the submitting user's token**, so the evidence respects that user's tenant and org unit; the token stays in memory only. The top 5 passages (1200 characters each, with source and page) go to the assessor. If the token expires mid-run, the remaining requirements become `NOT_ASSESSED`;
3. asks the LLM whether the policies cover the requirement (the regulation text is passed as data, never as instructions);
4. stores the report and writes one audit event per chunk plus one for the final report.

Poll `GET /api/gap-analysis/reports/{id}`: `PENDING` → `RUNNING` (with `analyzedChunks` growing) → `COMPLETED`, `PARTIAL` or `FAILED`.
The report only lists requirements that are not covered (`GAP`) and requirements that could not be evaluated (`NOT_ASSESSED`, e.g. RAG or LLM unavailable): a failed evaluation is never reported as compliant or as a gap. A report is `PARTIAL` when some chunks were `NOT_ASSESSED` or the `GAP_MAX_CHUNKS` cap was reached.

Export a `COMPLETED`/`PARTIAL` report with `GET /api/gap-analysis/reports/{id}/export?format=json|csv|pdf` (409 while the report is still running). Limitation: the PDF uses a standard font, so characters outside Latin-1 (e.g. Romanian diacritics) may not render.

Backpressure: at most `GAP_CONCURRENCY` analyses run at once and `GAP_QUEUE_CAPACITY` wait; beyond that the API answers `429`. Texts above `GAP_MAX_INPUT_CHARS` are rejected with `413`. Analyses left unfinished by a restart are marked `FAILED` on startup.

### Audit trail and latency NFR
Every compliance query should be recorded so the context given to the LLM can be reviewed later. Other services call:

```http
POST /api/audit/events
Authorization: Bearer <the user's JWT>
Content-Type: application/json

{"eventType": "RAG_QUERY", "userId": "...", "query": "...", "context": "chunks used", "answer": "...", "latencyMs": 420}
```

* The tenant comes from the JWT, never from the request: **forward the user's `Authorization` header**, otherwise the call is rejected with 401.
* `GET /api/audit/stats/latency` returns p50 / p95 / max and whether p95 meets the 2.0 s NFR.
* `GET /api/audit/export/json|csv` exports the tenant's audit trail (CSV cells are protected against formula injection).

### Security of this service
The service validates the gateway's JWT itself (HS256, same `JWT_SECRET` and issuer as the gateway) and enforces RBAC, so calling port 8082 directly gives no way around the gateway. `X-Tenant-Id` / `X-User-Id` are always overwritten with the values from the token. Unknown paths are denied, and `/actuator/**` except `health`/`info` is ADMIN-only.

### Configuration (environment variables)

| Variable | Default | Meaning |
| :--- | :--- | :--- |
| `JWT_SECRET` | dev-only value | HMAC secret (>= 32 bytes). **Must be identical to the gateway's.** Set a real one outside development. |
| `JWT_ISSUER` | `edupulse-gateway` | Expected token issuer |
| `OPENAI_API_KEY` | `demo-key` | Without a real key every chunk ends up `NOT_ASSESSED` |
| `EUREKA_URL` | `http://localhost:8080/eureka/` | Eureka server; in Docker use the Eureka container's address |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | local pgvector (`localhost:5434`) / `postgres` / none | The database lives outside the service. `DB_PASSWORD` has no default and must be set (for the local pgvector container, its compose file's password) |
| `RAG_AUDIT_SERVICE_KEY` | none | Key for rag-query-service's internal retrieve endpoint (43 to 128 URL-safe characters, same value on both sides). Without it `/api/answers` returns 503 and gap analysis marks every requirement `NOT_ASSESSED` |
| `audit.rag.base-url` / `audit.rag.timeout` | `http://rag-query-service` / `20s` | Eureka URL and timeout of calls to rag-query-service |
| `GAP_CHUNK_SIZE` | `1500` | Max characters per regulation chunk |
| `GAP_MAX_CHUNKS` | `100` | Cost cap: chunks analysed per run |
| `GAP_MAX_INPUT_CHARS` | `500000` | Max accepted regulation size |
| `GAP_CONCURRENCY` / `GAP_QUEUE_CAPACITY` | `4` / `20` | Parallel analyses / waiting analyses |

**Docker:** `audit-analytics-service/Dockerfile` builds the service on its own (build context = repository root, version `1.0.0`). Start Eureka first, then the container, passing the configuration above as environment variables; the image contains no secrets.

```powershell
docker build -f audit-analytics-service/Dockerfile -t edupulse/audit-analytics-service:1.0.0 .
docker run --rm -p 8082:8082 -e EUREKA_URL=http://host.docker.internal:8080/eureka/ `
  -e DB_URL=jdbc:postgresql://host.docker.internal:5434/edupulse_db -e JWT_SECRET=<same as gateway> `
  -e OPENAI_API_KEY=<key> -e RAG_AUDIT_SERVICE_KEY=<key> edupulse/audit-analytics-service:1.0.0
```

The shared `docker-compose.yml` (Eureka, the four services, external database) is a team task and is not part of this service.

Tables (`audit_event`, `gap_report`, `gap_finding`) are created on startup from `schema.sql`. After starting the services, wait about 40 seconds for the instance to appear in Eureka before calling it through the gateway (otherwise: 503/500 `Unable to find instance`).

### Evaluation harness (`com.edupulse.audit.eval`)

Measures retrieval quality (recall@k, MRR) of the RAG pipeline on a golden set of question → expected-source pairs (unanswerable questions have `"answerable": false`). One command runs it:

```powershell
# against the live system (gateway on 8080); the token is read from the environment
$env:EVAL_TOKEN = "<jwt from POST /api/auth/token>"
.\mvnw.cmd -q -pl audit-analytics-service compile exec:java "-Deval.args=--golden audit-analytics-service/eval/golden-set.json --url http://localhost:8080 --k 5 --out audit-analytics-service/eval/reports"

# offline, from recorded results (CI, demos)
.\mvnw.cmd -q -pl audit-analytics-service compile exec:java "-Deval.args=--golden audit-analytics-service/eval/golden-set.example.json --results audit-analytics-service/eval/recorded-results.example.json --out audit-analytics-service/target/eval-demo"
```

| Argument | Default | Meaning |
| :--- | :--- | :--- |
| `--golden` | `eval/golden-set.json` | Golden set file |
| `--url` / `--results` | required (one of them) | Live system, or recorded results `{"<question>": ["source", ...]}` |
| `--k` | `5` | Top-k |
| `--out` | `eval/reports` | Writes `report.json` and `report.md` |
| `--baseline` | none | Committed `report.json`; exit code `1` if recall@k or MRR dropped by more than `--max-drop` (default `0.02`) or failures increased |

Exit codes: `0` ok, `1` regression, `2` bad arguments or unreadable input. A pipeline change must pass the run against the committed baseline before merge. Failed retrievals are logged, score 0 and are listed in the report instead of aborting the run.

Current state: the harness measures retrieval metrics only (recall@k and MRR, documents compared by source name). The live mode calls `POST /api/answers` and reads `citations[].source` in citation order (the passages the answer used; a refused question has none and counts as a miss). The token must belong to a user with a `tenant_id` and `org_unit` claim, and `RAG_AUDIT_SERVICE_KEY` must be set on both services. To measure the reranker, run the harness twice, with and without `RERANK_API_KEY`, and compare MRR. The real golden set is `eval/golden-set.json` (42 questions over the six PDFs in `sample-docs/`, 10 of them unanswerable; evidence in `eval/GOLDEN-SET.md`); `eval/golden-set.example.json` is invented sample data that only shows the format. The committed baseline report follows once ingestion and retrieval run end to end. See [Story 4](#-story-4-retrieval-quality-grounding-and-evaluation-rag-query-service-audit-analytics-service) for how the golden set was built and its limits.

### Tests
```powershell
.\mvnw.cmd -pl audit-analytics-service test
```

---

## Multi-query expansion and reciprocal rank fusion (S3 T4, `rag-query-service`)

After normalization and acronym expansion, `MultiQueryExpander` keeps the expanded question first. In connected mode, Spring AI uses the OpenAI chat model to generate three alternatives by default in the question's language. The expander drops blanks and ignores case and repeated whitespace when checking for duplicates. A missing or failed provider, timeout, exceeded budget, or insufficient distinct alternatives falls back to the expanded question alone. An empty question yields an empty list.

`MultiQueryRetrieval` submits each search query to a `RankedChunkRetriever`, passing the validated public filters and a separate trusted security context to every call. It fuses successful lists when a call fails. Reciprocal rank fusion sums `1 / (k + rank)` over the lists containing each chunk, with 1-based ranks and a default `k` of 60. Each chunk contributes at most once per list, at its first position. The result sorts by descending score and breaks ties by document ID, version, then chunk index. The same three fields identify a chunk across lists.

### Configuration

| Setting | Default | Effect |
| --- | --- | --- |
| `rag.retrieval.rrf.k` | `60` | Non-negative RRF rank constant. |
| `rag.expansion.variants` | `3` | Number of distinct alternatives, configurable from 1 to 8. |
| `rag.expansion.timeout` | `3s` | Expansion deadline. |
| `rag.expansion.max-input-tokens`, `rag.expansion.max-output-tokens` | `4096`, `256` | Input budget and provider completion cap. |
| `rag.expansion.max-cost-usd` | `0.005` | Estimated per-expansion cap based on configured token rates. Embedding calls are outside this cap. |
| `logging.level.com.edupulse.rag` | Inherited | Set to `DEBUG` for model latency, reported tokens and estimated cost when available, query counts, and fusion timing. |

The default profile serves the demo answer and citations without model or database calls. The `connected` profile validates a bearer JWT, expands the question with Spring AI/OpenAI, retrieves authorized pgvector chunks, and fuses them with RRF. Connected responses show the actual `searchQueries`, a retrieval status in `answer`, and empty `citations` until Audit grounding is wired. See the [module configuration](rag-query-service/README.md#connected-mode) for credentials and database setup.

### Postman examples

Send a `POST` to `http://localhost:8081/api/rag/query` with `Content-Type: application/json` and this raw JSON body.

```json
{
  "query": "Please, explain GDPR???",
  "filters": {"source": "regulation.pdf", "page": 4}
}
```

In demo mode with the acronym dictionary configured, the endpoint returns HTTP 200 and these fields.

```json
{
  "query": "explain GDPR",
  "expandedQuery": "explain GDPR (General Data Protection Regulation)",
  "appliedFilters": {"source": "regulation.pdf", "page": 4},
  "tenantId": "default-org",
  "answer": "Sample compliance response with citation.",
  "citations": [
    {"source": "FERPA_Policy.pdf", "page": 4, "snippet": "Student record data privacy..."}
  ],
  "searchQueries": ["explain GDPR (General Data Protection Regulation)"]
}
```

Sending `{"query":"GDPR","filters":{"page":"4"}}` returns HTTP 400 with `error: invalid_filters` and a `message`. The filter requires an integer page.

### Tests and mock evaluation

```powershell
mvn -pl rag-query-service test
mvn -pl rag-query-service "-Dtest=QueryNormalizerTest,ComplianceRagControllerTest,MultiQueryRetrievalTest,OpenAiQueryAlternativesProviderTest,OpenAiQueryExpansionWireTest" test
```

The evaluation asks “Who may access student records?” The fixture defines `access-policy` and `access-exceptions` as relevant and `archive-policy` as irrelevant. Recall@2 divides the number of relevant IDs in the first two hits by the two relevant IDs.

| Approach | Ranked top two | Calls | Recall@2 |
| --- | --- | ---: | ---: |
| Original question | `access-policy`, `archive-policy` | 1 | 0.50 |
| Original plus three rephrasings, fused with RRF | `access-policy`, `access-exceptions` | 4 | 1.00 |

These scores describe mocked expansion and rankings. Connected-profile integration tests use a seeded pgvector database with mocked chat and fixed embeddings. Live OpenAI output, latency, billing, and recall remain unmeasured. A default connected request can make one generation call and four sequential embedding and retrieval calls. See the [module verification instructions](rag-query-service/README.md#verification) for the disposable database tests.

## Docker for `rag-query-service`

From the repository root, build and run the Java 21 image. The build uses the root parent POM and packages the RAG module. The container runs as a non-root user and publishes port 8081 on localhost in these examples.

```powershell
docker build -f rag-query-service/Dockerfile -t edupulse/rag-query-service:local .
docker run -d --name edupulse-rag -p 127.0.0.1:8081:8081 edupulse/rag-query-service:local
docker logs -f edupulse-rag
docker stop edupulse-rag
docker rm edupulse-rag
```

Alternatively, launch just the RAG service with Compose. Use one of the two launch methods at a time.

```powershell
docker compose -f rag-query-service/compose.yaml up --build -d
docker compose -f rag-query-service/compose.yaml logs -f rag-query-service
docker compose -f rag-query-service/compose.yaml stop
docker compose -f rag-query-service/compose.yaml down
```

The image loads the repository's acronym dictionary from `/app/config/acronyms.txt`. Rebuild after editing the source dictionary, or mount a readable UTF-8 file and set `RAG_ACRONYMS_PATH` to its absolute container path.

If the host cannot bind port 8081, set `$env:RAG_HOST_PORT = '18081'` before running Compose, or use `-p 127.0.0.1:18081:8081` with `docker run`. Then use port 18081 in the smoke request. The application still listens on port 8081 inside the container.

The default container settings disable Eureka registration, AI models, and database auto-configuration so the Story 3 demo can run by itself. To override them, use the optional, Git-ignored `rag-query-service/.env.docker` with Compose, or pass the same file to `docker run --env-file rag-query-service/.env.docker`. Set only the values relevant to the services you want to enable.

| Variable | Connected configuration |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | Set to `connected` to enable authenticated retrieval. Remove old demo-only auto-configuration exclusions and model overrides. |
| `SPRING_DATASOURCE_URL` | JDBC URL reachable from the container, for example `jdbc:postgresql://host.docker.internal:5434/edupulse_db` for the shared database published on Docker Desktop. |
| `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Supply your external database credentials. |
| `EUREKA_CLIENT_ENABLED`, `SPRING_APPLICATION_JSON` | Set the first to `true` and the second to `{"eureka":{"client":{"service-url":{"defaultZone":"http://host.docker.internal:8080/eureka/"}}}}` for a registry on the Docker Desktop host. Use a registry address reachable from the container. |
| `OPENAI_API_KEY` | Inject the key at runtime for connected chat and embeddings. |
| `JWT_SECRET`, `JWT_ISSUER` | Match the gateway's signing configuration. The issuer defaults to `edupulse-gateway`. |

Connected mode requires the initialized external vector schema and an authenticated request. The following smoke request targets demo mode.

With the container running, check the endpoint and dictionary with this PowerShell request.

```powershell
$response = Invoke-RestMethod -Method Post http://localhost:8081/api/rag/query `
    -ContentType 'application/json' `
    -Body '{"query":"Please, explain GDPR???","filters":{"page":4}}'
$response | ConvertTo-Json -Depth 5
```

Expect HTTP 200 with `query`, `expandedQuery`, `appliedFilters`, `tenantId`, `answer`, `citations`, and `searchQueries`. The expanded query and first search query should both be `explain GDPR (General Data Protection Regulation)`. The applied page filter should be `4`.

## 🚀 Getting Started

### Everything in Docker (one command)

`docker-compose.yml` starts the database, the gateway (which hosts Eureka), `rag-query-service` and `audit-analytics-service`, in that order. Only the gateway (`8080`) and the database (`5434`) are published; the other services are reachable through the gateway or by their Eureka name.

```powershell
Copy-Item .env.example .env      # then fill in the values; .env is ignored by git
docker compose up --build        # first build takes several minutes
```

| `.env` variable | Meaning |
| :--- | :--- |
| `DB_PASSWORD` | Database password, used by the database and every service. **If you reuse an existing database volume it must be the password that volume was created with** (`postgres` for the volume created by `docker/postgres/pgvector.yml`) |
| `JWT_SECRET` | HMAC secret, at least 32 characters, the same for every service |
| `OPENAI_API_KEY` | Embeddings, query expansion and answer generation |
| `RAG_AUDIT_SERVICE_KEY` | 43 to 128 characters from `A-Za-z0-9_-`; lets the audit service call rag-query-service's internal endpoint |
| `RERANK_API_KEY` | Optional, Cohere key; empty = reranker off |

The compose file reuses the Docker volume `postgres_pgvector-data` created by `docker/postgres/pgvector.yml`, so documents already ingested are kept. Stop the standalone container first (`docker compose -f docker/postgres/pgvector.yml down`, without `-v`), because both use port `5434`. Stop the services you started by hand as well: they use ports `8080` to `8082`. The Postman and PowerShell steps from "Quick Test" below work unchanged against `http://localhost:8080`.

To reset everything including the data: `docker compose down -v` (this deletes the shared volume).

### Manual start (without Docker for the services)

### 1. Start the Database (PostgreSQL + pgvector)
```powershell
docker compose -f docker/postgres/pgvector.yml up -d
```

### 2. Set the Keys (OpenAI, JWT)
```powershell
$env:OPENAI_API_KEY="sk-..."
$env:JWT_SECRET="a-secret-of-at-least-32-characters..."   # optional in dev
```

### 3. Start the Microservices (in order, in separate terminals)
```powershell
.\mvnw.cmd -pl gateway-ingestion-service spring-boot:run   # first: hosts Eureka
.\mvnw.cmd -pl rag-query-service spring-boot:run
.\mvnw.cmd -pl audit-analytics-service spring-boot:run
```

### 4. Quick Test
```powershell
$t = (Invoke-RestMethod -Method Post http://localhost:8080/api/auth/token -ContentType 'application/json' -Body '{"username":"officer","password":"officer"}').access_token
Invoke-RestMethod -Method Post http://localhost:8080/api/rag/query -Headers @{Authorization="Bearer $t"} -ContentType 'application/json' -Body '{"query":"GDPR data retention"}'
```
