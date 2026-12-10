# Agentic Studio (Java 17)

A minimal, zero-framework Java 17 implementation of an agentic content creation platform (InVideo-style). It turns a one-liner story premise into a structured screenplay, locks characters/locations/props in a versioned **Story Bible**, generates continuity-chained storyboard frames with drift detection, and stitches them into episode videos.

## Pipeline Architecture

```text
  One-Liner Idea
        │
        ▼
┌───────────────────┐      ┌──────────────────────────────┐
│  1. Screenplay    │─────▶│  2. Story Bible & Locking    │
│  (LlmClient)      │      │  - Alias deduplication       │
└───────────────────┘      │  - Canonical IDs & versions  │
                           │  - Ref images + fixed seeds  │
                           └──────────────┬───────────────┘
                                          │
                                          ▼
┌───────────────────┐      ┌──────────────────────────────┐
│  4. Episode Video │◀─────│  3. Storyboard Generation    │
│  (VideoGenerator) │      │  - Grounded prompts + scales │
└───────────────────┘      │  - prevFrameUrl continuity   │
                           │  - Post-gen drift auto-retry │
                           └──────────────┬───────────────┘
                                          │
                                   (Asset Revised)
                                          ▼
                           ┌──────────────────────────────┐
                           │  Surgical Regeneration       │
                           │  - Bump asset version        │
                           │  - Mark affected frames STALE│
                           │  - Re-gen only STALE shots   │
                           └──────────────────────────────┘

## Running

```bash
mvn compile exec:java   # zero setup: runs the whole pipeline on the in-memory store
mvn test                # domain tests + JDBC store tests on H2 (PostgreSQL mode)
```

`-Dexec.args="--demo=all"` also runs a two-episode Detective Kabir mystery in the same store to show multi-project isolation.
Any other argument is used as a custom premise, e.g. `mvn compile exec:java -Dexec.args="A retired astronaut named Leela builds a rocket in Goa"`.

## Persistence: `ProjectStore`

`ProductionPipeline` depends only on the `ProjectStore` interface, so the same pipeline runs on either implementation:

| Store | Used when | Notes |
|---|---|---|
| `InMemoryStore` | default | zero setup |
| `JdbcProjectStore` | `DATABASE_URL` is set | plain JDBC against PostgreSQL; creates its tables from `schema.sql` on startup |

Besides save/load, the interface has one operation: `reviseAsset(projectId, revisedAsset)`, which commits a new asset version and marks the frames that depend on it `STALE` as a single unit.

### Schema choices ([`schema.sql`](src/main/resources/schema.sql))

- **Project-scoped keys.** Ids such as `SH-1` and `CHAR-001` are unique only inside a project, so every table is keyed by `(project_id, id)` and child rows cascade from their parent.
- **Deduplication enforced by the database.** `asset_aliases` stores every name an asset answers to, canonical name included, in normalized form under `PRIMARY KEY (project_id, normalized_alias)`. Two assets can never claim the same name, even if the application has a bug.
- **ACID revisions with optimistic locking.** `reviseAsset` runs in one transaction: `UPDATE assets ... SET version = version + 1 WHERE id = ? AND version = ?`. If no row matches, someone else revised the asset first: the store throws `ConcurrentModificationException` and writes nothing.
- **Indexed STALE invalidation.** `frame_asset_versions` records which version of each asset a frame was rendered with. An index on `(project_id, asset_id, asset_version)` lets that same transaction mark exactly the dependent frames `STALE` with one `UPDATE`, without scanning storyboards. Because `STALE` is stored, a crash during regeneration leaves those frames queued for the next run instead of silently out of date.
- **Portable DDL.** Lists (a shot's asset refs, a video's shots) are child tables with an `ordinal` column rather than arrays or JSON, so the same schema runs on PostgreSQL and on H2 in tests.

### Running against PostgreSQL

```bash
docker run -d --name studio-pg -p 5432:5432 -e POSTGRES_USER=studio -e POSTGRES_PASSWORD=studio -e POSTGRES_DB=studio postgres:16
DATABASE_URL=postgres://studio:studio@localhost:5432/studio mvn compile exec:java
```

`DATABASE_URL` accepts either the `postgres://user:pass@host:port/db` form or a JDBC URL such as `jdbc:postgresql://localhost:5432/studio?user=studio&password=studio`.
