# SwiftDeliver — documentation index

Start with the root [`README.md`](../README.md) for the quick tour. This folder
groups every document by section so each part of the project can be read on its
own.

## Sections at a glance

| Section | Where | What it covers |
| :--- | :--- | :--- |
| **AI / ML** | [`ml/`](../ml/README.md) · [`ai/`](ai/) | Offline training, evaluation reports, the v2 model notes, AI audit material, naming glossary |
| **Architecture** | [`architecture/`](architecture/) | Whole-platform overview, module map, project report, advancement by section |
| **Operations** | [`operations/`](operations/) | API reference, demo runbook, deployment, field collection, RAG bundle |
| **Project history** | [`project/`](project/) | Sprints, session reports, definition of done, conversation export |
| **Security** | [`security/`](security/) | Security scripts, briefing PDF |
| **Presentation & reference** | [`presentation/`](presentation/) · [`reference/`](reference/) | Examiner dossier, revision sheets, proof annexes, reference PDFs |
| **Code sections** | [`backend/`](../backend/README.md) · [`frontend/`](../frontend/README.md) · [`scripts/`](../scripts/README.md) | Spring Boot app, Next.js app, operational scripts |
| **Archive** | `../archive/` (gitignored) | Old DB snapshots, scratch helper scripts, course material |

---

## AI / ML

The model is a **trajectory integrity model** (movement anomaly scoring), not a
fraud verdict — see [`GLOSSARY.md`](GLOSSARY.md).

| File | What it is |
| :--- | :--- |
| [`../ml/README.md`](../ml/README.md) | How to run training, evaluation and parity checks |
| [`../ml/MODEL_V2.md`](../ml/MODEL_V2.md) | Current v2 protocol and the OSRM holdout numbers |
| [`ai/AI_AUDIT_ONE_PAGER.md`](ai/AI_AUDIT_ONE_PAGER.md) · [`.pdf`](ai/AI_AUDIT_ONE_PAGER.pdf) · [`.tex`](ai/AI_AUDIT_ONE_PAGER.tex) | Two-page defence sheet |
| [`ai/AI_AUDIT_RUNBOOK.md`](ai/AI_AUDIT_RUNBOOK.md) | Audit Q&A, honest limits, v1 numbers (banner inside) |
| [`ai/AI_AUDIT_BENCHMARK.md`](ai/AI_AUDIT_BENCHMARK.md) | Why a Random Forest; detector comparison |
| [`ai/AI_AUDIT_EVIDENCE.md`](ai/AI_AUDIT_EVIDENCE.md) | Captured v1 live evidence |
| [`GLOSSARY.md`](GLOSSARY.md) | Anomaly vs exception vs suspicion vs fraud; legacy name map |
| [`ai/INTEGRITY_SIGNALS.md`](ai/INTEGRITY_SIGNALS.md) | Independent signals panel: states, thresholds, honest limits |

## Architecture

| File | What it is |
| :--- | :--- |
| [`architecture/ABAC.md`](architecture/ABAC.md) | Attribute-Based Access Control: subject/resource/action attributes and policy matrix |
| [`architecture/MQTT_TOPICS.md`](architecture/MQTT_TOPICS.md) | Semantic MQTT topic grammar for GPS telemetry |
| [`architecture/PROJECT_OVERVIEW.md`](architecture/PROJECT_OVERVIEW.md) | The whole platform in one document |
| [`architecture/SYSTEM_ARCHITECTURE.md`](architecture/SYSTEM_ARCHITECTURE.md) | Module map, data flows, AI subsystem |
| [`architecture/SWIFTDELIVER_REPORT.md`](architecture/SWIFTDELIVER_REPORT.md) | Project report (innovation, baseline, limits) |
| [`architecture/ADVANCEMENT_BY_SECTION.md`](architecture/ADVANCEMENT_BY_SECTION.md) | Framing document mapped to delivered code |

## Operations

| File | What it is |
| :--- | :--- |
| [`operations/API_REFERENCE.md`](operations/API_REFERENCE.md) | Every endpoint, request/response shapes, roles |
| [`operations/DEMO.md`](operations/DEMO.md) | Ten-minute demo runbook |
| [`operations/DEPLOY.md`](operations/DEPLOY.md) | Public-cloud deployment on a free tier |
| [`operations/FIELD_COLLECTION.md`](operations/FIELD_COLLECTION.md) | Opt-in field collection runbook (0/150, disabled by default) |
| [`operations/KEYCLOAK.md`](operations/KEYCLOAK.md) | Keycloak/OIDC resource-server mode, browser PKCE flow, RP-initiated logout, realm and mapping |
| [`operations/LOAD_TEST.md`](operations/LOAD_TEST.md) | Read-path + InfluxDB write-path probes and the VPS decision |
| [`operations/MIGRATIONS.md`](operations/MIGRATIONS.md) | Flyway versioned schema migrations, baseline strategy, `validate` mode and limits |
| [`operations/OBSERVABILITY.md`](operations/OBSERVABILITY.md) | Actuator/Prometheus metrics on the management port, `X-Request-Id` correlation, alert rules, single-instance limits |
| [`operations/RAG_FILES.md`](operations/RAG_FILES.md) · [`RAG_FILES.zip`](operations/RAG_FILES.zip) | RAG assistant bundle and explanation |

## Project history

| File | What it was |
| :--- | :--- |
| [`project/PROJECT_SUMMARY.md`](project/PROJECT_SUMMARY.md) | Short project summary |
| [`project/DEFINITION_OF_DONE.md`](project/DEFINITION_OF_DONE.md) | Done rule for sprint tickets |
| [`project/SPRINT_1_BACKLOG.md`](project/SPRINT_1_BACKLOG.md) · [`SPRINT_1_REVIEW.md`](project/SPRINT_1_REVIEW.md) | Sprint 1 backlog and review |
| [`project/SESSION_3_REPORT.md`](project/SESSION_3_REPORT.md) · [`SESSION_3_BASELINE_RUN.txt`](project/SESSION_3_BASELINE_RUN.txt) | Session 3 report and baseline transcript |
| [`project/CONVERSATION_EXPORT_2026-11-03.md`](project/CONVERSATION_EXPORT_2026-11-03.md) | Historical working conversation |

## Security

| File | What it is |
| :--- | :--- |
| [`security/SECURITY_SCRIPT.md`](security/SECURITY_SCRIPT.md) · [`SECURITY_SCRIPT_STRUCTURED.md`](security/SECURITY_SCRIPT_STRUCTURED.md) | Security presentation scripts |
| `security/Briefing sécurité — SwiftDeliver.pdf` | Security briefing |

## Presentation & reference

| Path | What it is |
| :--- | :--- |
| [`presentation/SwiftDeliver_Resume_Avancement_Structure_Fonctionnalites/`](presentation/SwiftDeliver_Resume_Avancement_Structure_Fonctionnalites/) | Examiner dossier, revision sheet, deep guide, hardening proofs (`preuves/`) |
| [`reference/en.pdf`](reference/en.pdf) · [`reference/fr.pdf`](reference/fr.pdf) | Reference PDFs kept for the project |

---

## Jury pack

| File | What it is |
| :--- | :--- |
| [`jury/SwiftDeliver_Complete_Project_Dossier.pdf`](jury/SwiftDeliver_Complete_Project_Dossier.pdf) · [HTML source](jury/SwiftDeliver_Complete_Project_Dossier.html) | **62-page standalone project dossier** (P0 post-review revision, commit `01fbcab`, 29 Dec 2026) for an independent AI/expert evaluation: full product, architecture, data model, API, security, AI/ML protocol + limits, measurements, operations, roadmap, API catalogue, glossary, copy-paste evaluation prompt and Appendix D “Things to remember” — no source files needed |
| [`jury/SwiftDeliver_Things_To_Remember.pdf`](jury/SwiftDeliver_Things_To_Remember.pdf) · [HTML source](jury/SwiftDeliver_Things_To_Remember.html) | **3-page quick revision sheet** (same P0 state): verified numbers, precise answers to hard questions, P0 changes, demo-day reminders, post-exam blockers, “do not claim” list |
| [`jury/SwiftDeliver_Soutenance_FR.pdf`](jury/SwiftDeliver_Soutenance_FR.pdf) · [PPTX editable](jury/SwiftDeliver_Soutenance_FR.pptx) | **12-slide French defence deck** (16:9, P0 commit `01fbcab`, 29 Dec 2026): problème/valeur, architecture, parcours, preuve & sécurité, IA, résultats synthétiques, limites F1–F7, P0 fixes, vérifications (rehearsal 15/15 ~103 s), dettes, conclusion/démo — speaker notes dans le PPTX |
| [`jury/SwiftDeliver_Claims_To_Evidence.pdf`](jury/SwiftDeliver_Claims_To_Evidence.pdf) · [HTML source](jury/SwiftDeliver_Claims_To_Evidence.html) | **1-page claims-to-evidence sheet** (French): every key claim mapped to its exact evidence and tagged MESURÉ / SYNTHÉTIQUE / ALGÈBRE / NON FAIT / LIMITE |
| [`jury/SwiftDeliver_Fraud_Model_Dataset_Features.png`](jury/SwiftDeliver_Fraud_Model_Dataset_Features.png) · [HTML source](jury/SwiftDeliver_Fraud_Model_Dataset_Features.html) | **Fraud/trajectory model dataset features screen**: real extract of 18/200 v2 Python/Java parity vectors with all 8 input features, per-fix score/flag and definitions — explicitly not a PostgreSQL table; training dataset is generated offline and synthetic |
| [`jury/SwiftDeliver_Etat_Avancement_Architecture_FR.pdf`](jury/SwiftDeliver_Etat_Avancement_Architecture_FR.pdf) · [PDF complet (slides + notes)](jury/SwiftDeliver_Etat_Avancement_Architecture_FR_Complet.pdf) · [PPTX editable](jury/SwiftDeliver_Etat_Avancement_Architecture_FR.pptx) | **15-slide French “État d’avancement & Architecture” deck** (30 Dec 2026, baseline P0 `01fbcab` / docs-UI `a8b72c3`): project presentation, current state, **changes since the last review (16 → 30 Dec: ABAC, OIDC/Keycloak, SSE, MQTT/TLS, InfluxDB, Flyway, observability, P0, docs)**, detailed architecture (backend/frontend components, services & runtime, technologies by layer, two data flows, transversal security/privacy/observability, deployment/CI/evidence, limits & conclusion). The **19-page `_Complet.pdf`** appends the detailed speaker notes to the slides; editable PPTX keeps the notes too |
| [`jury/TECHNOLOGY_DECISIONS.md`](jury/TECHNOLOGY_DECISIONS.md) | One-page technology defence: constraints, measured numbers, decision matrix, alternatives **not** benchmarked, safe jury statement |
| [`jury/OFFLINE_DEMO.md`](jury/OFFLINE_DEMO.md) | Exam-room/offline runbook: standard coordinates, no-Nominatim booking, hotspot plan, backup-video checklist, morning preflight |

> **AI audit documents:** `ai/AI_AUDIT_BENCHMARK.md`, `ai/AI_AUDIT_RUNBOOK.md`
> and `ai/AI_AUDIT_ONE_PAGER.md` are **historical v1** material (60 trees,
> threshold 0.82). The current shipped model is v2 (120 trees, threshold 0.775):
> see [`../ml/MODEL_V2.md`](../ml/MODEL_V2.md) and the current-numbers block at
> the top of the runbook.

## Legacy names

The UI and docs were renamed to *trajectory integrity / movement anomaly*; the
API fields (`fraud`, `/admin/fraud/*`), Java classes (`TrajectoryFraudService`,
`FraudTrailStore`) and DB column keep their original names for compatibility.
The mapping is in [`GLOSSARY.md`](GLOSSARY.md).
