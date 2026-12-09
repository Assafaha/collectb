# Collectb

Authenticated Digital Collectibles (ADC) platform: brands define collections and collectible templates and issue ADCs to
collectors, with custodial wallets and blockchain (Polygon ERC-721) as the proof layer. A Spring Boot modular monolith
(Java 27) plus an Angular admin/brand portal. See `CLAUDE.md` for architecture, conventions and workflow, and `docs/` for design.

## Quick start (Windows)

Prerequisites: Docker Desktop running, JDK 27 (`JAVA_HOME` or a JDK under `~/.jdks`), Node.js.

```powershell
powershell -File scripts/dev.ps1
```

Starts Postgres and MinIO (Docker), the API on http://localhost:8080 and the portal on http://127.0.0.1:3000, waits until both
answer and opens the browser. The Maven modules are rebuilt before the API starts; stop a running API to pick up code changes. Logs: `collectb-platform-api/target/dev-logs/{api,portal}.log`.

| Command | What it does |
|---|---|
| `.\scripts\dev.ps1 -NoBrowser` | start without opening the browser |
| `.\scripts\dev.ps1 -ResetDb` | drop all tables first, so the schema and dev seed data rebuild from empty (deletes local data) |
| `.\scripts\dev.ps1 -Storage local` | skip MinIO (media uploads are then unavailable) |
| `.\scripts\dev.ps1 -Action status` | show containers and what listens on :8080 and :3000 |
| `.\scripts\dev.ps1 -Action stop` | stop the API and portal (`-WithContainers` also stops Docker) |

Full options and examples: the header of `scripts/dev.ps1` (or `Get-Help .\scripts\dev.ps1 -Full`).

Sign in with a seeded development user: see `docs/dev-seed-data.md` (development only, never used outside local/test databases).

## Tests

```bash
# backend (Testcontainers, needs Docker); -Dtest is required because Surefire skips *IT by default
./mvnw -pl collectb-platform-api -am test -Dtest='*IT,*Test,*Tests' -Dsurefire.failIfNoSpecifiedTests=false

# portal (inside collectb-admin-portal/)
npx ng test --watch=false     # unit tests
npm run build                 # production build
npm run e2e                   # browser tests against the running stack, see e2e/README.md
```

## Where to look

- `CLAUDE.md` - commands, architectural invariants, conventions, working workflow.
- `docs/design/` - architecture validation and the product/tech design.
- `docs/dev-seed-data.md` - seeded development data and users.
- `docs/backlog/` - the MVP backlog.
