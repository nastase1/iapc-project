# Ingestion & Lifecycle Management Implementation Guide

This document details the exact architecture, technical decisions, and step-by-step implementation performed for the **`gateway-ingestion-service`** module, covering all tasks assigned to Teo:
- **Story 1 Task 1 (S1 T1)**: PDF & Document Ingestion with Complete Metadata in `pgvector`
- **Story 1 Task 2 (S1 T2)**: Checksum-Based Update & Atomic Replacement
- **Story 2 Task 1 (S2 T1)**: Resilient Internet & Remote Source Ingestion with Anti-SSRF Security
- **Story 2 Task 2 (S2 T2)**: Multi-Version Document Lifecycle & Demotion

---

## 1. Story 1 Task 1 (S1 T1): PDF & Document Ingestion Pipeline

### Objective
Ingest binary PDF files (and other formats: HTML, DOCX, Plain Text/Markdown) page-by-page, split text into configurable overlapping chunks, compute cryptographic checksums, enrich every chunk with the standard metadata schema, and store them into `pgvector` without duplicates.

### Step-by-Step Implementation

#### Step 1.1: Cryptographic Checksum Generation
- **Class**: `DocumentParserService.java`
- **Action**: Before parsing text, the raw byte array of the file is hashed using `MessageDigest.getInstance("SHA-256")`.
- **Outcome**: A 64-character hexadecimal SHA-256 string is generated (`checksum`), uniquely identifying document content.

#### Step 1.2: Multi-Format Document Parsing
- **Class**: `DocumentParserService.java`
- **Supported Formats**:
  - `application/pdf`: Processed using Spring AI's `PagePdfDocumentReader`. It reads the PDF page-by-page, assigning exact `pageNumber` (starting at 1) to each page's extracted text. If primary PDF extraction fails (e.g. malformed trailer), it falls back to raw text fallback parsing.
  - `text/html`: Cleaned and stripped of executable scripts, stylesheets, and dangerous tags via `ContentSanitizer.sanitizeToText()`, returning pure text.
  - `application/vnd.openxmlformats-officedocument.wordprocessingml.document` (DOCX): Processed via `TikaDocumentReader`.
  - `text/plain` / `text/markdown`: Decoded via UTF-8 string encoding.
- **Data Structure**: Yields a `ParsedDocument` record containing `docId`, `sourceName`, `checksum`, and a list of `ParsedPage(pageNumber, text)`.

#### Step 1.3: Configurable Text Chunking & Metadata Enrichment
- **Class**: `DocumentChunkerService.java`
- **Action**:
  - Chunks text based on properties defined in `application.yaml` (`edupulse.ingestion.chunk-size: 800`, `edupulse.ingestion.chunk-overlap: 100`).
  - Text slices are created per page using a sliding window: `step = max(1, chunkSize - chunkOverlap)`.
  - Every generated chunk document (`org.springframework.ai.document.Document`) is assigned a deterministic RFC 4122 type 3 UUID derived from `tenant_id:doc_id:version:chunk_index`.
  - Every chunk receives the standard metadata map:
    - `doc_id`: Unique document identifier (e.g., `doc-gdpr-01`).
    - `version`: Version string (default `1.0`).
    - `source`: File name or URL (e.g., `gdpr-2016-679.pdf`).
    - `page`: Specific page number where chunk originates.
    - `chunk_index`: 0-based sequential chunk counter across the document.
    - `checksum`: SHA-256 hash of the full document.
    - `is_latest`: Boolean flag indicating current active state (default `true`).
    - `valid_from`: ISO-8601 validity timestamp or null.
    - `tenant_id`: Multi-tenant boundary identifier (e.g., `default-org`).
    - `org_unit`: Organizational unit (e.g., `compliance`).
    - `access_level`: Role/classification level (`PUBLIC`, `INTERNAL`, `CONFIDENTIAL`, `RESTRICTED`).

#### Step 1.4: Vector Store Persistence
- **Class**: `IngestionService.java`
- **Action**: Vectors and metadata are submitted to `VectorStore.accept(chunks)`, generating 1536-dimensional embeddings with OpenAI's `text-embedding-3-small` and storing them into PostgreSQL table `vector_store`.

---

## 2. Story 1 Task 2 (S1 T2): Update (Checksum) & Atomic Replacement

### Objective
Detect changes in uploaded documents by comparing the new SHA-256 checksum against existing records in PostgreSQL. If unchanged, skip re-indexing (idempotency). If changed, atomically remove obsolete chunks and insert new ones inside a database transaction.

### Step-by-Step Implementation

#### Step 2.1: Checksum State Querying
- **Class**: `IngestionService.getExistingChecksum()`
- **Action**: Interrogates PostgreSQL `vector_store` using `JdbcTemplate`:
  ```sql
  SELECT metadata->>'checksum' 
  FROM vector_store 
  WHERE metadata->>'doc_id' = ? 
    AND metadata->>'tenant_id' = ? 
    AND (metadata->>'version' IS NULL OR metadata->>'version' = ?) 
  LIMIT 1
  ```
- **Branches**:
  - `existingChecksum == null`: New document -> Proceed to index -> Return `SUCCESS`.
  - `existingChecksum.equals(newChecksum)`: Document is identical -> Skip vector embedding & DB write -> Return `ALREADY_UP_TO_DATE`.
  - `!existingChecksum.equals(newChecksum)`: Document has been modified -> Proceed to atomic update -> Return `UPDATED`.

#### Step 2.2: Transactional Atomic Chunk Replacement
- **Class**: `IngestionService.replaceChunksAtomically()`
- **Action**: Wraps chunk cleanup and new chunk insertion in a single `TransactionTemplate` execution block:
  ```java
  transactionTemplate.executeWithoutResult(status -> {
      if (isLatest) {
          demotePreviousVersions(docId, version, tenantId);
      }
      removeExistingChunks(docId, version, tenantId);
      vectorStore.accept(chunks);
  });
  ```
- **Cleanup Query**:
  ```sql
  DELETE FROM vector_store 
  WHERE metadata->>'doc_id' = ? 
    AND metadata->>'tenant_id' = ? 
    AND (metadata->>'version' IS NULL OR metadata->>'version' = ?)
  ```
- **Guarantee**: If embedding generation or insertion fails midway, the transaction rolls back, preventing orphaned or missing chunks.

---

## 3. Story 2 Task 1 (S2 T1): Resilient Internet Ingestion & Anti-SSRF Security

### Objective
Download and index remote web pages, remote PDF files, and repository markdown/text files. Enforce strict anti-SSRF security validation (using Nicol's security module). Ensure batch resilience: failures on blocked/unreachable URLs do not abort processing of the remaining batch items.

### Step-by-Step Implementation

#### Step 3.1: Security Layer Integration
- **Classes**: `UrlValidator.java`, `SafeFetcher.java`, `FetchPolicyProperties.java`, `ContentSanitizer.java`
- **Security Enforcements**:
  - **Protocol Filtering**: Rejects non-HTTPS schemes when `https-only: true`.
  - **No User Credentials**: Blocks URLs with embedded credentials (e.g. `https://user:pass@host`).
  - **Domain Allowlist**: Only domains configured in `INGESTION_ALLOWED_DOMAINS` (or subdomains) are accepted.
  - **Anti-SSRF DNS Resolution & IP Filtering**: Resolves host DNS and immediately blocks:
    - Loopback addresses (`127.0.0.1`, `localhost`, `::1`).
    - RFC 1918 private IPv4 subnets (`10.0.0.0/8`, `172.16.0.0/12`, `192.168.0.0/16`).
    - Link-local and CGNAT addresses (`169.254.0.0/16`, `100.64.0.0/10`).
    - Cloud instance metadata endpoints (`169.254.169.254`, AWS IPv6 `fd00:ec2::254`).
    - Multicast and IPv4-mapped IPv6 ranges.
  - **Safe Fetching & Redirect Loop Prevention**: Uses `HttpClient.Redirect.NEVER`, handles up to 3 redirects manually, re-validating the target URL at each hop through `UrlValidator`. Enforces strict stream size limits (default 5 MB) and read timeouts (10 seconds).
  - **HTML Sanitization**: Cleans active JavaScript and iframe payloads via `ContentSanitizer.sanitizeToText()`.

#### Step 3.2: Batch Orchestration & Per-Source Isolation
- **Class**: `WebIngestionService.java`
- **Action**: Iterates over URL batches inside an isolated `try-catch` block per item:
  ```java
  for (String url : request.urls()) {
      try {
          SafeFetcher.FetchedContent content = safeFetcher.fetch(url);
          IngestionResult result = ingestionService.ingest(
              fileName, content.body(), contentType, url, 
              request.version(), request.validFrom(), 
              request.isLatest(), tenantId, orgUnit, request.accessLevel()
          );
          itemResults.add(new BatchUrlIngestionResponse.UrlItemResult(url, result.status(), ...));
      } catch (UrlSafetyException e) {
          // Isolated: Record as BLOCKED, continue batch!
          itemResults.add(new BatchUrlIngestionResponse.UrlItemResult(url, "BLOCKED", e.getMessage(), 0));
      } catch (Exception e) {
          // Isolated: Record as FAILED, continue batch!
          itemResults.add(new BatchUrlIngestionResponse.UrlItemResult(url, "FAILED", e.getMessage(), 0));
      }
  }
  ```
- **Outcome**: A single blocked domain or unreachable server logs an error and updates that item's status without stopping the rest of the batch.

---

## 4. Story 2 Task 2 (S2 T2): Document Versioning & Demotion

### Objective
Support lifecycle management for evolving compliance documents. Accept parameters `version`, `valid_from`, and `is_latest`. When a newer document version arrives (`is_latest = true`), automatically and atomically demote all previous versions to `is_latest = false`.

### Step-by-Step Implementation

#### Step 4.1: API & Model Expansion
- **Classes**: `IngestionController.java`, `IngestionService.java`, `BatchUrlIngestionRequest.java`
- **Parameters**:
  - `version`: Document version string (e.g., `"1.0"`, `"2.0"`).
  - `valid_from`: Validity timestamp string (e.g., `"2026-12-05T00:00:00Z"`).
  - `is_latest`: Boolean flag (default `true`).

#### Step 4.2: Atomic Demotion Mechanism
- **Class**: `IngestionService.demotePreviousVersions()`
- **Action**: Uses PostgreSQL's `jsonb_set` function to update existing metadata in place without re-embedding vectors:
  ```sql
  UPDATE vector_store 
  SET metadata = jsonb_set(metadata::jsonb, '{is_latest}', 'false'::jsonb) 
  WHERE metadata->>'doc_id' = ? 
    AND metadata->>'tenant_id' = ? 
    AND (metadata->>'version' IS NULL OR metadata->>'version' != ?)
  ```
- **Workflow**:
  1. Version `1.0` is ingested: Chunks are saved with `version: "1.0"` and `is_latest: true`.
  2. Version `2.0` is ingested with `isLatest=true`:
     - `demotePreviousVersions()` updates all existing `doc_id` records in the tenant that do not match version `2.0`, setting their `is_latest` to `false`.
     - Version `2.0` chunks are inserted with `is_latest: true` and `valid_from: "2026-12-05T00:00:00Z"`.
  3. Queries filtering on `is_latest = true` instantly retrieve only Version `2.0` chunks, while historical queries can still target Version `1.0` via `version = "1.0"`.

---

## 5. Verification & Testing Evidence

All tasks are fully covered by automated JUnit 5 / AssertJ test suites:
- `DocumentParserServiceTest`: Verifies page-by-page PDF extraction, SHA-256 calculation, and plain text fallbacks.
- `DocumentChunkerServiceTest`: Verifies sliding-window chunk overlap, metadata inheritance, and deterministic RFC 4122 UUID generation.
- `IngestionServiceTest`:
  - `ingestsDocumentSuccessfullyWithMetadata()`: Complete S1 T1 flow.
  - `skipsIngestionWhenChecksumIsIdentical()`: S1 T2 idempotency.
  - `updatesDocumentWhenChecksumDiffers()`: S1 T2 atomic replacement.
  - `ingestsTwoVersionsAndDemotesPreviousVersionToIsLatestFalse()`: S2 T2 versioning and demotion validation.
- `UrlValidatorTest`: Anti-SSRF tests for IP blocks, loopbacks, cloud metadata, and domain allowlists.
- `WebIngestionServiceTest`: Validates multi-URL batching, content type detection, and per-source `UrlSafetyException` isolation.

All tests compile and pass with **100% SUCCESS** via `mvn test`.
