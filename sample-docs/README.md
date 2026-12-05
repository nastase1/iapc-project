# Sample documents

Shared test corpus for ingestion (S1) and the golden set (S4 T4). All files are unmodified copies of publicly published documents. Do not edit them: the golden set refers to their exact content, and the checksums below detect accidental changes.

| File | Document | Pages | Layout (what it tests) | Source | Reuse |
|---|---|---|---|---|---|
| `ferpa-34cfr99.pdf` | FERPA regulations, 34 CFR Part 99, complete (CFR 2020 edition, Subparts A to E) | 23 | two columns, numbered sections | [govinfo.gov](https://www.govinfo.gov/content/pkg/CFR-2020-title34-vol1/pdf/CFR-2020-title34-vol1-part99.pdf) | US government work, public domain |
| `ftc-safeguards-2021.pdf` | FTC Safeguards Rule final rule, 86 FR 70272 (9 Dec 2021) | 43 | **three columns**, Federal Register layout, preamble plus rule text | [govinfo.gov](https://www.govinfo.gov/content/pkg/FR-2021-12-09/pdf/2021-25736.pdf) | US government work, public domain |
| `hipaa-security-rule.pdf` | HIPAA Security Rule final rule, 68 FR 8334 (20 Feb 2003) | 48 | three columns, long preamble | [govinfo.gov](https://www.govinfo.gov/content/pkg/FR-2003-02-20/pdf/03-3877.pdf) | US government work, public domain |
| `nist-csf-2.0.pdf` | NIST Cybersecurity Framework 2.0 (CSWP 29, 26 Feb 2024) | 32 | **tables** (Core functions and categories), figures | [nvlpubs.nist.gov](https://nvlpubs.nist.gov/nistpubs/CSWP/NIST.CSWP.29.pdf) | US government work, public domain |
| `nist-sp800-30.pdf` | NIST SP 800-30 Rev. 1, Guide for Conducting Risk Assessments | 95 | **many tables** (risk scales, taxonomies), appendices | [nvlpubs.nist.gov](https://nvlpubs.nist.gov/nistpubs/Legacy/SP/nistspecialpublication800-30r1.pdf) | US government work, public domain |
| `gdpr-2016-679.pdf` | GDPR, Regulation (EU) 2016/679, consolidated text of 4 May 2016 | 78 | single column, recitals plus numbered articles | [Polish data protection authority mirror](https://bip.uodo.gov.pl/en/file/750) of the EUR-Lex text | EU legal text, reuse under the [Commission reuse policy](https://eur-lex.europa.eu/content/legal-notice/legal-notice.html) |

Notes:

- The GDPR copy states that it is a documentation tool with no legal effect; the authentic text is the Official Journal version on EUR-Lex. EUR-Lex and legislation.gov.uk block scripted downloads, hence the mirror.
- The Federal Register files contain a few non-extractable characters (for example in `RIN 3084-AB35`). That is intentional test material for the text extraction.

## Checksums (SHA-256)

```
ce9270e2aa81364b2caed2bcb451410fd3f229e578e2f4596fc69fc5d9cc219c  ferpa-34cfr99.pdf
bfce7badd3f7b1f9380022d6f5a3d30933db33a1722e6372ad43ba4876dea6b0  ftc-safeguards-2021.pdf
18e6c90c505143021c086d72fb93ac898ba2e078e2f1b8236e8ce2ff237c052c  gdpr-2016-679.pdf
5aa59d451d1a5a8697a0d2d0b0a62e581d886226f3510c6c870e1f9d0704f93d  hipaa-security-rule.pdf
3c31f46fee98cac0c4323453e5109291a213b4de7fef8c058af9bf67f717433c  nist-csf-2.0.pdf
f214087f0bdb35932a28c16eb93932a33c67a6edfb5e6f1638866bd201c98e04  nist-sp800-30.pdf
```

Verify: `cd sample-docs; sha256sum -c` against the block above.
