# Schema migrations (Flyway)

## What owns the schema now

| Piece | Role |
| :--- | :--- |
| `backend/src/main/resources/db/migration/V1__baseline_schema.sql` | Baseline schema as the old Hibernate `ddl-auto: update` had produced (10 tables, constraints, `deliveries`/`field_runs`/`trajectory_reviews`/`users` enum CHECKs, `vector` extension, `vector_store` for the optional assistant) |
| `backend/src/main/resources/db/migration/V2__hot_path_indexes.sql` | Indexes PostgreSQL does not create automatically: `deliveries(client_id, courier_id, status)`, `notifications(user_id)`, `field_runs(courier_id)`, `seal_tombstone(deleted_at)` |
| `spring.flyway.*` in `application.yml` | Flyway runs at startup on `classpath:db/migration` before Hibernate |
| `spring.jpa.hibernate.ddl-auto` | `${JPA_DDL_AUTO:validate}` — Hibernate only verifies entities match the schema; it no longer mutates it at boot |

### Existing database vs fresh database

`spring.flyway.baseline-on-migrate=true`, `baseline-version=1`:

- **Existing database** (created before Flyway, no `flyway_schema_history`):
  Flyway records a version-1 baseline and skips V1, then applies V2+. No data is
  touched; only the hot-path indexes are added.
- **Fresh / empty database**: Flyway runs V1, then V2+.

Both paths were exercised locally:

- Existing `delivery_db`: Flyway logged `Successfully baselined schema with version: 1`, applied `2 - hot path indexes`, Hibernate validation passed.
- Fresh `delivery_fresh_test` (only `CREATE EXTENSION vector` pre-run):
  `Migrating schema "public" to version "1 - baseline schema"`, then version 2,
  Hibernate validation passed, context test green.
- CI uses a fresh pgvector service container on every run: V1 + V2 apply before
  the 270-test backend suite.

## Adding a migration

1. Create `V3__short_description.sql` (never edit an applied file: Flyway checksums
   already-applied migrations and startup fails if they changed).
2. Write plain PostgreSQL DDL. On Postgres, DDL is transactional; prefer
   `CREATE INDEX IF NOT EXISTS` / `ALTER TABLE ... ADD COLUMN IF NOT EXISTS`
   where re-running is plausible.
3. Update the JPA entities to match. If they drift, `validate` fails at startup
   (and in the test suite) instead of silently diverging.
4. Run `mvn test` locally against Postgres, and ideally boot once against both an
   existing and an empty database.
5. Commit the migration with the entity change in the same PR.

## Operator commands

```powershell
# Inspect applied migrations / checksums
docker exec delivery_postgres psql -U admin -d delivery_db `
  -c "select installed_rank, version, description, success from flyway_schema_history order by installed_rank;"

# Intentionally bypass Flyway for a one-off debug boot (not for deployment)
$env:FLYWAY_ENABLED = "false"
```

## Honest limits

- **No undo/down scripts.** A bad migration is fixed with a forward migration
  (or a backup restore); local compose has no automated Postgres backup job.
- **V1 is a dump of the pre-Flyway Hibernate schema**, so constraint names on
  some FKs/unique keys are Hibernate-generated (`fk...`, `uk...`). They are
  stable now; renaming them requires a new migration.
- **Extension privilege.** V1 starts with `CREATE EXTENSION IF NOT EXISTS vector`.
  With the compose and CI `admin` user (superuser) this is fine. Existing
  managed databases (e.g. Render) already have `vector` installed and are
  baselined over V1; a brand-new managed database where the DB role cannot
  create extensions must have `vector` provisioned first.
- **`vector_store` is in V1** for completeness, and `ChatService` still runs its
  defensive `CREATE TABLE IF NOT EXISTS` because the RAG assistant is optional.
- **Run migrations once per deployment.** With the current single backend
  instance Flyway runs at startup; if the backend is ever scaled horizontally,
  run migrations as a separate one-shot job (or enable Flyway on only one
  instance) so two instances do not race on the history table.
