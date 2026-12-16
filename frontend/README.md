# Frontend — Next.js

Role-based dashboard for Admins, Couriers and Clients: live tracking map,
deliveries workflow, handover codes, the movement-integrity panel, and the RAG
assistant widget.

## Run & build

```powershell
cd frontend
npm ci
npm run dev          # http://localhost:3000
npm run build        # production build (also what the Docker image runs)
npm run lint
```

Docker (from the repository root): `docker compose up -d --build frontend`.

## Layout

| Path | What it contains |
| :--- | :--- |
| `src/app/` | Routes: `/`, `/login`, `/register`, `/offline`, `/dashboard`, `/dashboard/deliveries`, `/dashboard/notifications`, `/dashboard/profile` |
| `src/app/dashboard/deliveries/` | `AdminView.js`, `CourierView.js`, `ClientView.js` |
| `src/components/` | Shared UI: maps, modals, `FraudTag` / `FraudTrailModal` (movement-integrity badge and score curve), chat widget, toasts, navigation |
| `src/context/` | `AuthContext` |
| `src/lib/api.js` | The single fetch wrapper for the backend API |
| `public/` | Static assets |
| `verify_*.js` / `verify_*.mjs` | Playwright verification scripts run against the live stack |
| `rehearse_demo.js` | Timed end-to-end demo rehearsal |
| `Dockerfile`, `next.config.mjs`, `package.json` | Build, proxy rewrites and container image |

## Related docs

- [Demo runbook](../docs/operations/DEMO.md)
- [API reference](../docs/operations/API_REFERENCE.md)
- [Project overview](../docs/architecture/PROJECT_OVERVIEW.md)
- [Glossary](../docs/GLOSSARY.md) — the badge is a movement-anomaly signal, not a fraud verdict
