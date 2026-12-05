# RAG pgvector retrieval adapter

The default Spring configuration runs the demo endpoint without a database or model API key. The `connected` profile registers `PgVectorRankedChunkRetriever` and `RetrievalIdentityVerifier`. The current HTTP controller still returns the Story 3 demo response. The adapter is available to server-side callers.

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

Server-side callers must pass the signed token to `RetrievalIdentityVerifier.verify` and use the returned context for the current request. The verifier checks the signature, issuer, expiration, and required subject, tenant, org unit and role claims. Both supported gateway roles can retrieve `PUBLIC` chunks in their own tenant and org unit. Additional access levels and org-unit grants need a shared policy. Request headers and arbitrary caller-created contexts cannot authorize this adapter.

The adapter binds public filters and verified scope together before the SQL limit, compares `valid_from` as a timestamp with time zone, and orders by ascending cosine distance. Returned evidence contains source, optional page, text and raw cosine similarity for that search. RRF still deduplicates by document ID, version and chunk index and uses list positions. Database and embedding failures propagate as failures. No matches return an empty list.

The current query favors deterministic ranking within the authorized set. It may sort matching rows instead of using HNSW, so measure query plans and latency against representative data before tuning. Grounding and the controller-to-retriever call remain future work.

## Verification

```powershell
mvn -pl rag-query-service test
```

The unit suite requires no database or paid API credentials. For the optional pgvector test, use a **disposable** PostgreSQL 16 database with the pgvector extension available. Load `src/test/resources/pgvector-fixture.sql` once with `psql -v ON_ERROR_STOP=1 -f` and the database connection parameters. Set `RAG_PGVECTOR_IT_URL`, `RAG_PGVECTOR_IT_USER` and `RAG_PGVECTOR_IT_PASSWORD` for that database. Then run:

```powershell
mvn -pl rag-query-service "-Dtest=PgVectorRankedChunkRetrieverIT" test
```

The test queries actual pgvector inside a read-only transaction and supplies a fixed test vector in place of the external embedding call. It checks ranking, typed metadata, time-zone-equivalent timestamps, and access scope against the seeded fixture.
