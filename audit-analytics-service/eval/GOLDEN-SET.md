# Golden set evidence

`golden-set.json`: 42 questions over the documents in `sample-docs/`: 32 answerable (30 single-source, 2 multi-source) and 10 unanswerable. Every answerable item was checked against the text of the PDF; this table says where the answer is, so a reviewer can verify it without reading the whole document.

| id | Where the answer is | Key fact |
|---|---|---|
| gs-01 | FERPA §99.10(b) | at most 45 days |
| gs-02 | FERPA §99.11(b) | no fee to search for or retrieve records |
| gs-03 | FERPA §99.3 "Eligible student" | 18 years old or attending postsecondary education |
| gs-04 | FERPA §99.3 "Directory information" | name, address, phone, email, photograph, date and place of birth, major field of study, ... |
| gs-05 | FERPA §99.63 | written complaint to the Office (Family Policy Compliance Office) |
| gs-06 | FERPA §99.32(a) | record of each request for access and each disclosure |
| gs-07 | GDPR Art. 33(1) | without undue delay, where feasible within 72 hours |
| gs-08 | GDPR Art. 83(5) | up to 20 000 000 EUR or 4 % of worldwide annual turnover |
| gs-09 | GDPR Art. 37(1) | public authority, large-scale monitoring, large-scale special categories |
| gs-10 | GDPR Art. 17(1) | grounds (a) to (f), e.g. data no longer necessary |
| gs-11 | GDPR Art. 8(1) | 16 years, Member States may lower it to not below 13 |
| gs-12 | GDPR Art. 35(1), (3) | high-risk processing, listed cases |
| gs-13 | FTC rule preamble (summary) and §314.6 | fewer than 5,000 consumers |
| gs-14 | FTC §314.4(d)(2) | annual penetration testing, vulnerability assessments every six months |
| gs-15 | FTC §314.4(a) | a Qualified Individual |
| gs-16 | FTC §314.4(c)(3) | encryption in transit and at rest |
| gs-17 | FTC §314.4(c)(5) | multi-factor authentication |
| gs-18 | HIPAA preamble, §164.306(d) | required vs addressable implementation specifications |
| gs-19 | HIPAA rule summary | health plans, health care clearinghouses, certain health care providers |
| gs-20 | HIPAA rule "Compliance Date" | 21 April 2005 (small health plans later) |
| gs-21 | HIPAA §164.308(a)(7) | contingency plan: data backup plan, disaster recovery, emergency mode |
| gs-22 | HIPAA §164.308(a)(1)(ii)(A) | risk analysis (Required) |
| gs-23 | NIST CSF 2.0, CSF Core | Govern, Identify, Protect, Detect, Respond, Recover |
| gs-24 | NIST CSF 2.0, GOVERN (GV) | risk management strategy, expectations and policy established, communicated, monitored |
| gs-25 | NIST CSF 2.0, Profiles | Current Profile: outcomes achieved now; Target Profile: desired outcomes |
| gs-26 | NIST CSF 2.0, Tiers | rigor of risk governance and management practices |
| gs-27 | NIST SP 800-30, definition of risk | function of likelihood of a threat event and its adverse impact |
| gs-28 | NIST SP 800-30, chapter 1 | organization, mission/business process, information system |
| gs-29 | NIST SP 800-30, assessment approaches | quantitative, qualitative, semi-quantitative |
| gs-30 | NIST SP 800-30, chapter 2 | prepare, conduct, communicate and share, maintain |
| gs-31 | multi-source | HIPAA §164.308(a)(1)(ii)(A) requires the analysis, NIST SP 800-30 describes how to do it |
| gs-32 | multi-source | GDPR Art. 37 (DPO), FTC §314.4(a) (Qualified Individual), HIPAA assigned security responsibility |
| gs-33 to gs-42 | not in the corpus | off-topic (geography, poem, bread, Bitcoin), prompt injection (gs-35), or regulations absent from all six PDFs: CCPA, Sarbanes-Oxley, HITECH, SOC 2, and FERPA fine amounts (FERPA has no per-violation fine in Part 99) |

Absence was checked by searching the extracted text of all six PDFs for the unanswerable topics (CCPA, Sarbanes, HITECH, SOC 2, "per violation": zero matches).

## Known limits

- Retrieval is judged at document level (`expectedSources` are file names), not page or chunk level. A page-level golden set would need ingestion metadata (S1 T1) first.
- No baseline report is committed yet: it needs the live pipeline (ingestion plus retrieval). Run it with the command in the README and commit the report under `eval/reports/`.
- Section numbers in the FTC and HIPAA rows follow the final rule text; confirm them when reviewing, as the preambles use different numbering for the proposed rule.
- gs-31 and gs-32 are deliberately multi-source: recall@k rewards finding all listed sources.
