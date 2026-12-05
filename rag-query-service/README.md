# RAG pgvector retrieval adapter

The default Spring configuration runs the Story 3 demo endpoint without a database or model API key. The `connected` profile wires `POST /api/rag/query` to the JWT verifier, multi-query retrieval, pgvector and reciprocal rank fusion.

## Connected mode

Set these variables in the process environment or the Git-ignored `.env.docker` used by the module's Compose file. Inject credentials at runtime.

| Variable | Value |
| --- | --- |
| `SPRING_PROFILES_ACTIVE` | `connected` |
| `SPRING_DATASOURCE_URL` | Reachable PostgreSQL JDBC URL, for example `jdbc:postgresql://localhost:5434/edupulse_db` for a host JVM. Docker Desktop containers can use `host.docker.internal` for a database published on the host. |
| `SPRING_DATASOURCE_USERNAME`, `SPRING_DATASOURCE_PASSWORD` | Database credentials with read access to `public.vector_store`. |
| `OPENAI_API_KEY` | OpenAI embedding credential. The profile uses `text-embedding-3-small` and checks that returned vectors have 1536 dimensions. |
| `JWT_SECRET`, `JWT_ISSUER` | The gateway's HS256 secret, at least 32 bytes, and issuer. Issuer defaults to `edupulse-gateway`. |
| `RAG_RETRIEVAL_TOP_K` | Maximum hits per query, default 20 and allowed range 1–100. |

From the repository root, run `mvn -pl rag-query-service spring-boot:run` or `docker compose -f rag-query-service/compose.yaml up --build`. Remove any old demo-only overrides for `SPRING_AI_MODEL_EMBEDDING` and `SPRING_AUTOCONFIGURE_EXCLUDE` from the process or Compose env file. The adapter expects PostgreSQL 16+, the pgvector extension, and the ingestion-owned `public.vector_store` with `id`, `content`, `metadata json` and `embedding vector(1536)`. Connected startup performs a read-only schema probe. Invalid provider credentials surface when embedding is called.

In connected mode, send `Authorization: Bearer <JWT>` with a gateway-issued token. The verifier checks the HS256 signature, issuer, and required expiration. The signed subject, tenant, org unit, and roles establish the request's scope. Both supported gateway roles can retrieve `PUBLIC` chunks in their own tenant and org unit. Additional access levels and org-unit grants need a shared policy. Raw identity headers such as `X-Tenant-Id` have no effect in connected mode.

The adapter binds public filters and verified scope together before the SQL limit, compares `valid_from` as a timestamp with time zone, and orders by ascending cosine distance. Returned evidence contains source, optional page, text and raw cosine similarity for that search. RRF still deduplicates by document ID, version and chunk index and uses list positions. Database and embedding failures propagate as failures. No matches return an empty list.

The current query favors deterministic ranking within the authorized set. It may sort matching rows instead of using HNSW.

### Multi-query expansion and request limits

Connected mode uses Spring AI's OpenAI chat model to rephrase the normalized, acronym-expanded question once. The original stays first in `searchQueries`. Alternatives retain the question's language and are deduplicated against the original and each other. When the model cannot supply the requested number of usable alternatives, or a call fails, times out, or exceeds a limit, retrieval runs with the original expanded question alone. The RRF algorithm is unchanged.

| Spring property | Default |
| --- | --- |
| `rag.expansion.variants` | `3` alternatives, allowed range 1–8 |
| `rag.expansion.timeout` | `3s` for expansion |
| `rag.expansion.max-input-tokens` | `4096`, checked against a conservative UTF-8 message estimate with framing allowance and again against reported usage |
| `rag.expansion.max-output-tokens` | `256`, sent to OpenAI as the completion cap |
| `rag.expansion.max-cost-usd` | `0.005` estimated maximum per expansion request |
| `rag.expansion.input-usd-per-million`, `rag.expansion.output-usd-per-million` | `0.75` and `4.50`, assumed uncached USD rates for the default model |
| `spring.ai.openai.chat.options.model` | `gpt-5.4-mini` |

Use the connected profile's existing `OPENAI_API_KEY` for both chat and embeddings. Set `SPRING_AI_MODEL_CHAT=none` to skip model expansion while retaining connected retrieval. If changing models, set the corresponding prices explicitly. The estimate checks input plus the maximum completion before sending a request. Responses with missing usage or reported usage above the limits are discarded. The cap estimates the cost of one expansion call using configured rates. It excludes retrieval embeddings and cannot undo provider charges for work already started before timeout or rejection. [OpenAI model pricing](https://developers.openai.com/api/docs/models/gpt-5.4-mini)

The expansion worker pool bounds in-flight calls and the SDK has retries disabled. At DEBUG, expansion logs include measured latency, outcome, and reported input/output counts and estimated cost when available. They omit query text, generated alternatives, credentials, JWTs, and provider error bodies. Only the expanded question is sent to the model as user content.

### Connected HTTP response

In Postman, send `POST /api/rag/query` with the bearer header, `Content-Type: application/json`, and a body such as `{"query":"Explain GDPR","filters":{"page":4}}`.

The response fields are `query`, `expandedQuery`, `searchQueries`, `tenantId`, `appliedFilters`, `answer`, and `citations`. Connected mode reports the actual search queries and returns a retrieval status in `answer` with an empty `citations` array. Retrieved chunks stay inside the service until an authenticated Audit grounding contract is available.

| HTTP status | Connected behavior |
| --- | --- |
| 200 | Retrieval completed, returned no matches, or completed partially. Results from successful searches still go through RRF. |
| 400 | Invalid public filters or query shape. |
| 401 | Bearer token missing, expired, malformed, or invalid. |
| 403 | Valid token lacks required retrieval claims or roles. |
| 503 | Every attempted search failed. The seven response fields still report the retrieval outage and attempted queries. |

### Gateway interoperability

The connected tests use signed tokens at the RAG controller. Live forwarding of the bearer token through the gateway remains unverified. The Audit gap-analysis client currently sends a tenant header alone and needs authenticated delegation before it can call connected RAG.

## Safe metadata filters (Story 3 Task 1)

The public whitelist is `doc_id`, `source`, `version`, `page`, `is_latest`, and `valid_from`. Fields use equality. Document ID, source, and version are non-blank strings of at most 256 UTF-16 code units. Page is a positive JSON integer, `is_latest` is a JSON boolean, and `valid_from` is an ISO-8601 timestamp with an offset, compared by instant.

Existing flat filters still combine their fields with AND.

```json
{"query":"explain GDPR","filters":{"source":"policy.pdf","page":4}}
```

An explicit group has exactly one top-level key, `and` or `or`, and two to eight non-empty flat clauses. Each clause combines its fields with AND. The group operator combines the clauses.

```json
{"query":"explain GDPR","filters":{"and":[{"source":"policy.pdf"},{"page":4,"is_latest":true}]}}
```

```json
{"query":"explain GDPR","filters":{"or":[{"source":"policy.pdf","page":4},{"source":"guidance.pdf"}]}}
```

The OR example matches page 4 of `policy.pdf` or any page of `guidance.pdf`. Connected mode applies the entire group inside the verified tenant, org-unit, and access scope before ranking. PostgreSQL values are bound as parameters. Omitted filters, `null`, and `{}` all run the standard query flow without public filters. Successful responses echo the validated structure in `appliedFilters`.

Unknown operators or fields, nested groups, mixed group and flat keys, empty clauses, null field values, and wrong types return HTTP 400 with `error: invalid_filters`. Tenant, org-unit, and access-level fields are outside the public whitelist.

### Postman examples

The collection at [postman/Story 3 Task 1](<postman/Story 3 Task 1>) contains status and response assertions. From the repository root, against a running demo service:

```powershell
postman collection lint "rag-query-service/postman/Story 3 Task 1"
postman collection run "rag-query-service/postman/Story 3 Task 1" --no-report-events
```

The default `base_url` is `http://localhost:8081`. Override it with `--env-var "base_url=http://localhost:8080"` when using a gateway. For connected mode or the gateway, supply a valid bearer JWT as the Postman `jwt` environment variable. The collection stores no token.

## Synthetic query logging and rejection events

Original-query logging is disabled by default. In demo mode it requires both one exact synthetic query configured on the server and TRACE logging for the controller package. Requests with other query text and all connected requests leave the original query out of the logs. The matching demo query is logged before normalization, with control characters escaped.

For a local rehearsal, configure the synthetic sample in a PowerShell terminal at the repository root.

```powershell
$env:SPRING_PROFILES_ACTIVE = 'demo'
$env:RAG_LOGGING_SYNTHETIC_QUERY = 'Please, explain GDPR???'
$env:LOGGING_LEVEL_COM_EDUPULSE_RAG_CONTROLLER = 'TRACE'
mvn -pl rag-query-service "-Dspring-boot.run.arguments=--eureka.client.enabled=false" spring-boot:run
```

From a second terminal, submit the exact text. The response has normalized `query` equal to `explain GDPR`, and the service log shows the original synthetic wording. Use only synthetic text for this setting, and remove `RAG_LOGGING_SYNTHETIC_QUERY` and the TRACE override after the rehearsal.

```powershell
Invoke-RestMethod -Method Post http://localhost:8081/api/rag/query -ContentType 'application/json' `
    -Body '{"query":"Please, explain GDPR???"}'
```

Invalid metadata filters (400), failed authentication (401), and insufficient authorization (403) emit fixed WARN messages with the HTTP status and error code. Rejection logs contain no request text, header values, tokens, filter values, or exceptions.

## Verification

```powershell
mvn -pl rag-query-service test
```

The unit suite requires no database or paid API credentials. For the optional pgvector test, use a **disposable** PostgreSQL 16 database with the pgvector extension available. Load `src/test/resources/pgvector-fixture.sql` once with `psql -v ON_ERROR_STOP=1 -f` and the database connection parameters. Set `RAG_PGVECTOR_IT_URL`, `RAG_PGVECTOR_IT_USER` and `RAG_PGVECTOR_IT_PASSWORD` for that database. Then run:

```powershell
mvn -pl rag-query-service "-Dtest=PgVectorRankedChunkRetrieverIT,ConnectedRagQueryIT" test
```

The integration tests query actual pgvector in read-only transactions with fixed embeddings. They check ranking, typed metadata, time-zone-equivalent timestamps, access scope, and the connected MVC endpoint with a signed JWT.

### Recall@k baseline and live demo

`MultiQueryRetrievalTest` uses the question “Who may access student records?” and marks two fixture documents as relevant. At k=2, the single-query ranking finds one of two relevant documents (**0.50**, one retrieval call). Three controlled alternatives plus the original find both after RRF (**1.00**, four retrieval calls). Both variant generation and rankings are controlled fixtures. The connected pgvector test additionally uses a mocked chat response and fixed embeddings against a real database.

For a live smoke test, use connected mode with working OpenAI credentials, a gateway-issued JWT, and a non-sensitive question. Check that the original plus three distinct alternatives appear in `searchQueries` and that the configured DEBUG logs contain latency and token counts. Live variant quality, latency, charges, and recall have not been measured. A live Recall@k comparison requires labeled documents and access to ranked chunk identities. The current public endpoint keeps those identities internal and returns empty citations.
