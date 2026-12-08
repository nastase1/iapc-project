# audit-analytics-service: documentație completă

Document despre tot ce conține microserviciul `audit-analytics-service` (Membru 3, Nicol Stancu): ce face, cum comunică cu celelalte servicii, ce s-a implementat, cum a fost verificat și ce nu e terminat. Descrierile vin din codul din repo și din rulările făcute pe sistem; unde ceva nu a fost verificat, e spus explicit.

## 1. Rolul serviciului

Serviciul rulează pe portul **8082** (Spring Boot 4.0.8, Java 21, Spring AI 2.0.1) și face trei lucruri:

1. **Audit trail și analitice:** înregistrează fiecare întrebare adresată sistemului, cu contextul exact trimis modelului, răspunsul și latența; calculează statistici de latență; exportă evenimentele.
2. **Gap analysis (workflow agentic):** compară o reglementare cu politicile existente și raportează cerințele neacoperite; exportă raportul în JSON, CSV și PDF.
3. **Story 4, calitatea răspunsurilor RAG:** reordonare (rerank), completare cu chunk-uri vecine (stitching), răspuns ancorat în context cu citări sau refuz, și evaluare pe un golden set.

Nu face ingestie de documente (Teo, `gateway-ingestion-service`) și nu face căutare vectorială (Elena, `rag-query-service`).

## 2. Cum comunică cu celelalte servicii

```text
client/Postman ──JWT──▶ GATEWAY :8080 (Teo; găzduiește Eureka, validează JWT, RBAC)
                          │ lb://audit-analytics-service
                          ▼
                  AUDIT :8082 ──(Eureka)──▶ RAG :8081  POST /internal/rag/retrieve
                    │  │  │                  Authorization: Bearer <JWT-ul userului>
                    │  │  │                  X-Audit-Service-Key: <cheie de serviciu>
                    │  │  └──▶ OpenAI (chat, prin Spring AI)
                    │  └─────▶ Cohere rerank (opțional)
                    └────────▶ PostgreSQL edupulse_db (tabele proprii + citire din vector_store)
```

| Partener | Mod de comunicare | Ce se transmite |
| :--- | :--- | :--- |
| Eureka (în gateway) | înregistrare ca `AUDIT-ANALYTICS-SERVICE`, cu IP (`prefer-ip-address`); URL din `EUREKA_URL` | adresa instanței |
| Gateway → audit | rutare `lb://`; rute: `/api/answers/**`, `/api/gap-analysis/**`, `/api/audit/**` | cererea utilizatorului, JWT-ul în `Authorization`, plus `X-Tenant-Id`, `X-User-Id` puse de gateway |
| Audit → RAG | `RestClient` cu load balancer prin Eureka, **direct, nu prin gateway** | JWT-ul utilizatorului și cheia de serviciu; răspuns: candidați și `partial` |
| RAG → audit | nu există | RAG nu apelează auditul, deci nu apare dependență circulară |
| Audit → OpenAI | Spring AI `ChatClient`, model `gpt-4o`, doar chat (fără embeddings) | context și întrebare |
| Audit → Cohere | opțional, `rerank-v3.5`; fără `RERANK_API_KEY` e oprit | întrebare și pasaje |
| Audit → PostgreSQL | tabele proprii (scriere) și `vector_store` (doar citire, pentru vecini) | vezi §6 |
| Alte servicii → audit | `POST /api/audit/events` există pentru ele; nu am verificat că vreunul îl apelează | eveniment de audit |

**Cuplare de date:** citirea din `vector_store` depinde de schema scrisă de ingestie (aceeași bază). Este o dependență de date, nu de cod; varianta curată ar fi ca RAG să întoarcă și vecinii.

## 3. API

| Endpoint | Roluri | Funcție |
| :--- | :--- | :--- |
| `POST /api/answers` | ADMIN, COMPLIANCE_OFFICER | întrebare → `{answer, citations, refused, partial}`; întrebarea are cel mult 2000 de caractere |
| `POST /api/gap-analysis/run` | ADMIN, COMPLIANCE_OFFICER | pornește analiza în fundal, răspunde 202 cu raport `PENDING` |
| `GET /api/gap-analysis/reports`, `/reports/{id}` | idem | lista și starea rapoartelor |
| `GET /api/gap-analysis/reports/{id}/export?format=json\|csv\|pdf` | idem | export; 409 cât timp raportul nu e gata |
| `POST /api/audit/events` | ADMIN, COMPLIANCE_OFFICER | înregistrează un eveniment |
| `GET /api/audit/events`, `/stats/latency`, `/export/json`, `/export/csv` | ADMIN | revizuire, p50/p95/max față de 2000 ms, export (exportul audit nu are PDF) |
| `/actuator/health`, `/actuator/info` | public | health |
| orice altceva | refuzat | `denyAll` |

Tenantul și utilizatorul vin întotdeauna din token, niciodată din body.

## 4. Pipeline-ul Story 4 (`POST /api/answers`)

| Pas | Implementare | Motiv |
| :--- | :--- | :--- |
| Scope | `tenant_id` și `org_unit` din token; lipsă → 403 | izolare de organizație |
| Retrieval | `RagQueryClient.retrieve` la RAG, timeout 20 s | candidați cu `cosineSimilarity` |
| Prefiltru | pragul **0,35**; dacă nu rămâne niciun pasaj, refuz **fără apel LLM** | economie și protecție |
| Rerank | Cohere `rerank-v3.5`, top-20 → top-5; la eroare sau când e oprit, primii 5 în ordinea de la RAG | căutarea vectorială e aproximativă |
| Stitching | vecini cu fereastra 1, buget 3000 de tokeni, suprapunere ≥ 20 de caractere eliminată; același `docId` și aceeași versiune; căutare limitată la tenant, org unit și nivel de acces | răspunsul poate fi tăiat între chunk-uri |
| Generare | context cu blocuri `[n] Source \| Version \| Page`; „răspunde doar din context"; `NO_ANSWER` când nu sunt dovezi; ignoră instrucțiunile din context | reduce halucinațiile |
| Validare | răspunsul trebuie să citeze cel puțin un bloc existent, iar toate `[n]` să existe; altfel e refuz | codul nu se bazează pe încrederea în model |
| Audit | `RAG_QUERY`, `RAG_REFUSED` sau `RAG_ERROR`, cu contextul trimis modelului și latența | reconstituire ulterioară |

Erori de retrieval către client: RAG 401 → 401, 403 → 403, 400 → 400, restul sau lipsa cheii → 503; se scrie `RAG_ERROR`. O eroare a LLM-ului scrie `RAG_ERROR` și devine 5xx. O scriere eșuată în audit se loghează și nu pică întrebarea.

## 5. Gap analysis

- `run` creează raportul `PENDING`; un pool limitat rulează **4** analize în paralel, cu coadă de **20** (peste: 429). Textul peste 500 000 de caractere dă 413.
- Reglementarea e împărțită după structură (titluri `Article`, `Section`, `1.2`, `#`), în bucăți de ~1500 de caractere, cel mult 100 de bucăți (peste: `PARTIAL`).
- Pentru fiecare bucată: retrieval la RAG **cu tokenul utilizatorului** (primele 5 pasaje, câte 1200 de caractere), apoi `LlmGapAssessor` întoarce `compliant`, `severity` (LOW/MEDIUM/HIGH), `finding`, `evidence`. Textul reglementării este tratat ca date, nu ca instrucțiuni.
- În raport intră doar `GAP` și `NOT_ASSESSED`. O evaluare eșuată nu e niciodată declarată conformă sau gap.
- Stări: `PENDING` → `RUNNING` → `COMPLETED` / `PARTIAL` / `FAILED`. La repornire, joburile neterminate devin `FAILED`.
- Tokenul rămâne doar în memorie. Dacă RAG îl respinge (de exemplu a expirat), restul bucăților devin `NOT_ASSESSED`, fără alte apeluri.
- Evenimente de audit: `GAP_ANALYSIS_CHUNK`, `GAP_ANALYSIS_REPORT`, `GAP_ANALYSIS_ERROR`.
- Export: JSON, CSV (protejat împotriva formula injection) și PDF (font standard, caracterele în afara Latin-1 pot să nu se afișeze).

## 6. Date

| Tabelă | Scriere/citire | Conținut |
| :--- | :--- | :--- |
| `audit_event` | scriere | tenant, user, tip, query, context, answer, latență, data |
| `gap_report` | scriere | stare, număr de bucăți (totale, analizate, eșuate) |
| `gap_finding` | scriere | cerința, statusul, severitatea, constatarea, dovada |
| `vector_store` | **doar citire** | chunk-uri cu metadate JSON (`tenant_id`, `org_unit`, `access_level`, `doc_id`, `version`, `chunk_index`) |

Tabelele proprii se creează la pornire din `schema.sql`. Din câte știu, nu există o politică de retenție pentru `audit_event`.

## 7. Securitate

- Validează singur JWT-ul (HS256, același `JWT_SECRET` și issuer `edupulse-gateway` ca gateway-ul), deci portul 8082 nu poate fi folosit ca ocolire a gateway-ului.
- `IdentityHeaderFilter` suprascrie `X-Tenant-Id` și `X-User-Id` cu valorile din token; un token fără tenant primește 403.
- Utilizatorii văd doar nivelul de acces `PUBLIC`, aliniat cu `rag-query-service`.
- Cheile (OpenAI, serviciu către RAG, parola bazei, secretul JWT) vin din mediu, nu din repo și nu din log-uri. Cheia de serviciu are format validat (43–128 de caractere URL-safe) și nu apare în mesajele de eroare.

## 8. Evaluare

- **Golden set:** `eval/golden-set.json`, **42** de întrebări peste 6 PDF-uri publice din `sample-docs/` (FERPA, FTC Safeguards, HIPAA Security Rule, NIST CSF 2.0, NIST SP 800-30, GDPR): 32 cu răspuns (2 cu mai multe surse) și 10 fără. Dovezile sunt în `eval/GOLDEN-SET.md`.
- **Harness:** o comandă măsoară recall@k și MRR, scrie `report.json` și `report.md`; `--baseline` face o poartă de regresie. Mod live (`--url`, apelează `/api/answers`) sau offline (`--results`).
- **Rezultat pe sistemul real (5 decembrie 2026, reranker oprit, `gpt-4o`, prag 0,35):**

| Metrică | Valoare |
| :--- | :--- |
| recall@5 | **0,823** |
| MRR | **0,844** |
| întrebări cu sursa corectă prima | 27 din 32 |
| întrebări fără răspuns refuzate | **10 din 10** |
| refuzuri false (cu răspuns în documente) | 5 (gs-01, 03, 04, 08, 31) |

- **Limite ale cifrelor:** o singură rulare, la nivel de document (nu de pagină), un refuz contează ca ratare, iar reranker-ul nu a fost măsurat. Pentru gs-03 și gs-31 contextul conținea textul relevant, dar modelul a refuzat; pentru gs-01, 04 și 08 nu am găsit răspunsul în context. Cauza exactă nu e stabilită, pentru că auditul păstrează mesajul de refuz, nu răspunsul brut al modelului.
- **Latență:** `GET /api/audit/stats/latency` a arătat p95 ≈ 2329 ms pe 3 eșantioane, deci cerința de 2 s nu e demonstrată. Timpul e probabil dominat de generarea cu LLM; cerința se referă la „semantic search", iar eu măsor tot pipeline-ul.

## 9. Teste

130 de teste automate, fără eșecuri, inclusiv pe Postgres real (cu `EDUPULSE_IT_DB`):

| Zonă | Ce acoperă |
| :--- | :--- |
| Reranker | scoruri egale, fallback la timeout, răspuns gol, index invalid, NaN |
| Stitching | margini de document, deduplicare, buget de tokeni, aceeași versiune |
| Grounding | 10 întrebări fără legătură refuzate cu 0 apeluri LLM, citări lipsă și invalide, praguri |
| Pipeline și audit | `RagPipelineTest`, `AuditedRagPipelineTest`, test pe baza reală |
| Căutare vecini | tenant, org unit, nivel de acces, altă versiune, `tenant_id` numeric |
| Client RAG | antete, mapare de status, fără cheie sau token, bean Spring |
| `/api/answers` | scope din token, erori mapate, audit fără token |
| Gap analysis | context, limită de pasaje, token respins, eșecuri parțiale |
| Securitate și evaluare | filtrul de identitate, metrici, golden set |

Nu sunt testate: încărcarea, căderea Eureka, rerank-ul real și `docker compose up` pentru tot stack-ul.

## 10. Livrare și configurare

- **Docker:** `audit-analytics-service/Dockerfile` (build cu contextul în rădăcina repo-ului, imagine `edupulse/audit-analytics-service:1.0.0`), construită și pornită în container cu health `UP`. `docker-compose.yml` comun, cu Eureka, baza și toate serviciile, e pe branch-ul `feature/docker-compose` (neîmpins) și **nu a rulat încă ca întreg**.
- **Variabile de mediu:** `JWT_SECRET`, `JWT_ISSUER`, `EUREKA_URL`, `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `OPENAI_API_KEY`, `RAG_AUDIT_SERVICE_KEY`, `RERANK_API_KEY` (opțional), `GAP_CHUNK_SIZE`, `GAP_MAX_CHUNKS`, `GAP_MAX_INPUT_CHARS`, `GAP_CONCURRENCY`, `GAP_QUEUE_CAPACITY`. Proprietăți `audit.*` pentru prag (`audit.grounding.min-similarity`), stitching (`audit.pipeline.*`), rerank (`audit.rerank.*`) și RAG (`audit.rag.*`).
- **Pornire locală:** în ordine, baza, gateway, RAG (profil `connected`, `RAG_INTERNAL_RETRIEVAL_ENABLED=true`, aceeași cheie de serviciu), audit.

## 11. Istoric de implementare (din `git log`)

| Data | Ce s-a livrat |
| :--- | :--- |
| 19 nov. 2026 | audit trail, statistici de latență și export; gap analysis asincron cu export de raport; validare JWT și RBAC în serviciu |
| 21 nov. 2026 | harness de evaluare (recall@k, MRR, poartă de regresie) |
| 28 nov. 2026 | golden set de 42 de întrebări; mutarea Story 4 în acest serviciu; înregistrarea fiecărei întrebări RAG în audit; PR #4 (`feature/s4-pipeline`) |
| 5 dec. 2026 | căutare de vecini limitată la tenant, org unit și nivel de acces; client pentru endpoint-ul intern al RAG; `POST /api/answers` cu ruta din gateway; gap analysis cu tokenul utilizatorului; Dockerfile și configurare din mediu; corectarea unui bug de pornire (`RagQueryClient` cu două constructoare); eliminarea parolei implicite din YAML; PR #9 |

## 12. Ce nu e terminat sau e provizoriu

- **Cerințe din `PLAN.md` încă deschise:** MRR înainte/după reranker (lipsește cheia Cohere) și comiterea raportului baseline (există local, necomis).
- Pragul 0,35 e provizoriu, necalibrat.
- Cauza celor 5 refuzuri false nu e stabilită; pasul următor e logarea răspunsului brut al modelului.
- Nu există streaming, deci nu se poate măsura timpul până la primul token.
- Utilizatorii văd doar `PUBLIC`; endpoint-ul intern al RAG nu primește filtre în v1.
- `partial: true` din RAG înseamnă că o parte din căutări au eșuat și dovezile pot fi incomplete.
- Exportul de audit nu are PDF; PDF-ul de gap analysis folosește font Latin-1.
- PDF-urile cu mai multe coloane produc snippet-uri cu text amestecat (extragerea ține de ingestie).
- Parola implicită `postgres` a revenit în `application.yaml` pe `main`, printr-un commit al lui Teo (`3988978`); GitGuardian o va semnala din nou.

## 13. Împărțirea responsabilităților

| Membru | Serviciu | Contribuție relevantă pentru audit |
| :--- | :--- | :--- |
| Nicol | `audit-analytics-service` | tot ce e descris mai sus |
| Teo | `gateway-ingestion-service` | gateway, Eureka, JWT, ingestie; în gateway am adăugat doar ruta și regula RBAC pentru `/api/answers/**` și un Dockerfile |
| Elena | `rag-query-service` | căutare hibridă, expansiune de interogări, endpoint-ul intern `/internal/rag/retrieve` |
