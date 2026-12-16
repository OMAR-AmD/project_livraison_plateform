# Backend — Spring Boot

The backend is a single Spring Boot application. It owns authentication,
deliveries, pricing/dispatch, real-time notifications, the in-process trajectory
integrity model, and the RAG assistant.

## Run & test

```powershell
cd backend
.\mvnw.cmd spring-boot:run                 # needs Postgres/Redis (see ../docker-compose.yml)
.\mvnw.cmd test                            # full suite
.\mvnw.cmd "-Dtest=TrajectoryFraudModelTest,FraudPredictionServiceTest" test
```

Docker (from the repository root): `docker compose up -d --build backend`.

## Layout

| Path | What it contains |
| :--- | :--- |
| `src/main/java/com/delivery/backend/modules/auth/` | Registration, login, JWT, failed-login rate limiting |
| `src/main/java/com/delivery/backend/modules/delivery/` | Core domain: deliveries, pricing, dispatch, proofs, handover, SSE positions |
| `src/main/java/com/delivery/backend/modules/ai/` | Trajectory integrity model/service/rule + RAG assistant |
| `src/main/java/com/delivery/backend/modules/field/` | Opt-in #5a field collection (disabled by default) |
| `src/main/java/com/delivery/backend/modules/notification/` | SSE notifications |
| `src/main/java/com/delivery/backend/config/` | Security, Redis, WebSocket, health, demo seeder |
| `src/main/java/com/delivery/backend/exception/` | Global error handling |
| `src/main/resources/application.yml` | Configuration (env-driven; no default secrets) |
| `src/main/resources/faq.txt` | RAG corpus |
| `src/main/resources/model/trajectory_fraud_rf.json(.gz)` | Shipped model artifact, loaded once at startup |
| `src/test/java/com/delivery/backend/` | Unit, parity and integration tests |
| `Dockerfile`, `pom.xml`, `mvnw` / `mvnw.cmd` | Build and container image |

## Model contract

`TrajectoryFraudModel` reads the gzipped JSON from the classpath and refuses to
start if it is missing or unparsable. The Java evaluator is pinned to
scikit-learn by `TrajectoryFraudModelTest` against
`src/test/resources/trajectory_fraud_rf_parity.json` (written by
`python ml/train_fraud_model.py`).

## Related docs

- [System architecture](../docs/architecture/SYSTEM_ARCHITECTURE.md)
- [API reference](../docs/operations/API_REFERENCE.md)
- [AI / ML section](../ml/README.md) · [Model v2](../ml/MODEL_V2.md)
- [Glossary](../docs/GLOSSARY.md)
