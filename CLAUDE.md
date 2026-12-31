# Collectb

Authenticated Digital Collectibles (ADC) platform: brands define collections and collectible templates, issue ADCs to collectors, with custodial wallets and blockchain (Polygon ERC-721) as the *proof* layer. Currently built: Identity, Brand, Catalog, and an Angular admin/brand portal. Collector, ADC/Ownership, Custody, Blockchain, Audit/History and Notification are designed but not implemented.

## Sources of truth (read before non-trivial work)

- `docs/design/mvp-architecture-validation.md` – working architecture: module boundaries, domain ownership, core sequence flows, backlog.
- `docs/design/platform-design-and-tech-stack.md` – the main product/tech design (also `Collectable Platform Design & Tech Stack.docx` in the repo root, same content): structured by topic, with field-level domain tables, cardinalities, brand onboarding, continuity, and a list of source inconsistencies (Appendix C). Search it by heading; don't read it whole.
- `docs/design/platform-design-and-tech-stack-old.md` and `Collectable Platform Design & Tech Stack (old).docx` – the earlier flat version (the markdown copy lost all nested tables). Superseded; consult only for history.
- `docs/backlog/kanban-tasks.{md,csv,json}` – the MVP backlog broken into small tasks with dependencies and acceptance criteria.
- `description.md` – chronological activity log (very large). Search it (`grep`) for history/rationale on a topic; never load it whole. Newest entries are at the bottom.
- Where the design doc and the code disagree (e.g. the doc says Java 21, the build uses Java 27), the code reflects later decisions — check `description.md` for why.

## Repository layout

Maven multi-module modular monolith (`pom.xml` is the reactor; Spring Boot 4.1, Java 27):

| Module | Owns |
|---|---|
| `collectb-identity` | Users, credentials, remembered browsers, roles, permissions, scoped role assignments, embedded Spring Authorization Server (OAuth2/OIDC, JWT) |
| `collectb-brand` | Brands, brand licensing; (planned, E13) versioned brand commercial terms (hold duration, platform fee, payout schedule) exposed through a port |
| `collectb-catalog` | Collections, collectible templates, media references, template lifecycle, `BrandCatalogPolicy` port |
| `collectb-collector` | Collector profiles, account status, eligibility (`CollectorEligibilityPolicy` port), admin suspend/reinstate/close with a status history |
| `collectb-adc` | ADC and ownership context: owns the `adc`, `edition_serial` and `edition_counter` tables, the `Adc` entity and its status guard; serial allocation, issuance, ownership, passport and registry entries are still to come |
| `collectb-custody` | Custodial wallets and the `CustodyPort` that hides the provider (K-01 to K-04: port and wallet types, `CustodyProvider` seam and sandbox provider, `CustodyService` on plain JDBC over its own tables `custody_account`, `custodial_wallet`, `custody_request`). No sibling dependencies |
| `collectb-blockchain` | The `BlockchainPort` that hides the chain and its provider (B-01 port, public value types and mint lifecycle; B-02 tables `blockchain_mint_request`, `blockchain_token`, `blockchain_event`, `blockchain_cursor`; B-03 `ChainProvider` seam and sandbox chain; B-04 `BlockchainService` (plain JDBC); B-05 `BlockchainReconciler`). No sibling dependencies |
| `collectb-pack` (planned, E13) | Pack definitions, slot rules, template pools, the review/MFA lifecycle and the "can every slot be filled" offerability port. Owns no pack instances or serials |
| `collectb-commerce` (planned, E13) | Checkout holds (purchase orders), payments, transactions, settlement and the brand payout ledger, purchase orchestration, `PaymentPort` with the mock adapter. Also sales between collectors (`trade_order`, `seller_payout`; TR-10 to TR-12). Money lives here, not in Brand |
| `collectb-market` | Bids between collectors (TR-09): `bid`, `bid_answer`, `bid_dismissal`, on plain JDBC. No money, no ownership, no sibling dependencies; composed in platform-api's `market` package |
| `collectb-community` | Brand chat rooms (CM-00): rooms, messages, who may take part, reports and moderation, on plain JDBC; brand and collector facts through `ChatBrandPolicy` and `ChatParticipantPolicy`. Endpoints live in platform-api. Off unless `collectb.community.enabled`. No sibling dependencies |
| `collectb-outbox` | Shared transactional outbox (E-01): the `outbox_event` table and `OutboxWriter`; no business logic, no sibling dependencies |
| `collectb-audit` | The audit log (E-03, D-11): the `audit_event` table, `AuditReader` (E-05) and `AuditWriter`, which can only add; `record` joins the caller's transaction, `recordAlone` is for failures and refusals. Ids and states only, never personal data beyond the IP address. A new change to accounts, roles, permissions or the second factor, and a new endpoint where platform staff open personal data, records itself (E-04). Depends only on `collectb-outbox` (correlation id) |
| `collectb-platform-api` | The Spring Boot app: composes modules, cross-context endpoints (`users`, `brandportal`, `admin`), adapters (e.g. `catalog/BrandCatalogPolicyAdapter`), **all Liquibase changelogs**, config, and **all integration tests** |
| `collectb-admin-portal` | Angular 22 SPA (PrimeNG, AG Grid, angular-oauth2-oidc, Vitest). Separate deployment; talks only to Platform API |
| `collectb-collector-portal` | Next.js 16 app (React 19, oidc-client-ts, Vitest), the public landing and collector surface (D-12, R-05). Own OAuth client `collectb-collector`; separate deployment; talks only to Platform API. Not a Maven module; read its `AGENTS.md` before changing it |

Module package convention: `com.example.collectb.<context>.{entity,model,repository,service,web,security,config}`.

## Commands

Prerequisites: **JDK 27 with `JAVA_HOME` set** (the system `java` on this machine may be an older JRE), Docker running.

```bash
docker compose up -d                       # local PostgreSQL 16 (container "collectb", db collectdb, port 5432)
./mvnw -q compile                          # fast compile check of all modules
./mvnw -q -DskipTests install              # needed once (and after module changes) so the API module can resolve its siblings
./mvnw -pl collectb-platform-api spring-boot:run       # run API on :8080 (default profile: development). Do NOT add -am: Maven then runs the goal on the parent POM, which has no main class
```

**One command for the whole local stack (Windows):** `powershell -File scripts/dev.ps1` starts Postgres + MinIO, the API (:8080, MinIO media storage; `-Storage local` to skip MinIO) the admin portal (:3000) and the collector portal (:3001), and opens the collector landing page (:3001) in the browser; `-Action stop` / `-Action status`; `-ResetDb` drops all tables first so Liquibase and the dev seed rebuild from empty (destroys local data). Logs in `collectb-platform-api/target/dev-logs/`.

Local JDK 27 lives at `C:\Users\assaf\.jdks\openjdk-27.0.1.1` (IntelliJ-managed); in a shell run `export JAVA_HOME="/c/Users/assaf/.jdks/openjdk-27.0.1.1"` first. A JVM crash (`hs_err_pid*.log` / `replay_pid*.log` in the repo root) happened once on JDK 27 and did not recur on retry — delete those files, don't commit them.

Tests: all backend tests live in `collectb-platform-api/src/test`. ITs use Testcontainers (`PostgresTestcontainerConfiguration`, needs Docker).
**Surefire does not pick up `*IT` classes by default** — plain `mvnw test` only runs `*Test`/`*Tests`. Always pass `-Dtest`:

```bash
# full backend suite
./mvnw -pl collectb-platform-api -am test -Dtest='*IT,*Test,*Tests' -Dsurefire.failIfNoSpecifiedTests=false
# one class / one method
./mvnw -pl collectb-platform-api -am test -Dtest=CatalogWorkflowIT -Dsurefire.failIfNoSpecifiedTests=false
./mvnw -pl collectb-platform-api -am test -Dtest='CatalogWorkflowIT#methodName' -Dsurefire.failIfNoSpecifiedTests=false
```

Frontend (run inside `collectb-admin-portal/`):

```bash
npm install
npm start          # ng serve on http://127.0.0.1:3000 (port fixed in angular.json; must match the OAuth redirect URIs in Oauth2ClientSeeder), proxies /api /oauth2 /login /mfa /logout /.well-known to :8080 (proxy.conf.json)
npx ng test --watch=false
npm run build      # production build — run it to verify frontend changes
npm run e2e        # Playwright browser tests against the running stack (scripts/dev.ps1); see e2e/README.md; needs E2E_PASSWORD in the gitignored e2e/.env.local
```

Collector portal (run inside `collectb-collector-portal/`; details and redirect URIs in its `README.md`):

```bash
npm install
npm run dev        # next dev on http://127.0.0.1:3001 (must match the collectb-collector redirect URIs in Oauth2ClientSeeder)
npm test           # Vitest
npm run lint
npm run build      # production build — run it to verify frontend changes
```

## Architectural invariants (do not break without an explicit user decision)

- **Modular monolith, strict ownership.** A module writes only its own tables and exposes application-level services/ports. No cross-module use of another module's repositories or JPA entities; compose in `collectb-platform-api` via ports + adapters (pattern: `BrandCatalogPolicy` in catalog, implemented by `BrandCatalogPolicyAdapter` in platform-api).
- **Liquibase owns the schema.** `ddl-auto=none`. Changelogs live under `collectb-platform-api/src/main/resources/db/changelog/changes/` and are registered in `db.changelog-master.xml`. **Pre-release rule (until the platform goes public): there is no deployed data, so write the schema as if for the first time. Edit existing changesets and seed data (e.g. `insert.sql`) in place and consolidate; do not add migration or backfill changesets for compatibility. After editing, recreate local databases (`docker compose down -v`); Testcontainers ITs already start empty. Once the platform is public, switch to new numbered changesets and never edit an applied one.**
- **Scope is separate from permission.** Permissions are `RESOURCE:ACTION`; role assignments carry `scope_type`/`scope_id` (e.g. Brand). Brand Admins see/manage only their managed Brands — never leak other-Brand assignments in lists or details. Brand membership is a brand-scoped role assignment; don't duplicate it in another table.
- **Domain terms:** Collection/Template = product definition (not owned). ADC = the issued business asset a collector owns. Blockchain token = proof only. Digital Passport = current profile + immutable versioned snapshots, off-chain.
- **Template lifecycle** `DRAFT → APPROVED → PUBLISHED` (+ retire) with independent review (author can't approve own work) and published content immutable.
- **MFA:** Catalog review/publish/retire require MFA except under the `development` profile bypass (`collectb.catalog.allow-development-mfa-bypass`). Startup must fail if the bypass is enabled with `prod`/`production`. Never weaken this for production.
- **Future issuance / pack / transfer flows** must be idempotent (idempotency key), concurrency-safe on edition/serial allocation, and treat provider/chain submission as pending until confirmed (persisted intent, reconciliation, outbox).
- Marketplace/trading and other non-MVP features are deferred unless the user changes scope. Exception (decided 2026-12-05, epic E13): **primary pack sales** (a collector buys a sealed pack from a brand; ADCs are created and minted only after confirmed payment, one mint batch per pack; sealed packs are transferable) are in scope. Resale, listings and trading stay deferred. Exception (decided 2026-12-27): a collector may send a single card to another collector for free; a collector may bid for a single card another collector owns, with the mock payment provider only until counsel and the provider answer (`docs/design/collector-trading.md`). See "Decision PK-01/PK-03" in `docs/design/mvp-architecture-validation.md` and the PK-00 board card.
- Open product decisions (e.g. pack composition/randomness, unopened-pack transferability) must be asked, not assumed.

## Conventions

- Auth: authorization_code + PKCE only (no password grant). Passwords hashed with Argon2 (BouncyCastle required at runtime).
- Dev seed users come from `insert.sql` (run by `005-seed-identity.xml` only in Liquibase context `dev-seed`, which the development profile enables and `DevSeedDataGuard` forbids in prod/production) and are listed, with their development-only passwords, in `docs/dev-seed-data.md` - the one designated place for them. Do not copy credentials into code, tests, or any other docs; keep that file in sync when the seed changes.
- Prefer existing patterns in neighbouring code over new abstractions. Keep REST DTOs in `web/` as records (`*Request`/`*Response`).
- Frontend: standalone Angular components under `src/app/features/<feature>/`; shared services/guards/grid helpers under `src/app/core/`. Use the existing AG Grid defaults/theme and PrimeNG components.
- Verification before calling work done: targeted backend tests for touched behavior (plus security-relevant regressions), `npx ng test --watch=false` and `npm run build` for portal changes.

## Working workflow

1. Non-trivial feature → plan first (plan mode), consulting the **architect** subagent for design/boundaries.
2. Implement in the main session.
3. Run the **test-runner** subagent for the relevant suites.
4. Review the diff with the **code-reviewer** subagent (or `/code-review`), and the **security** subagent for anything touching auth, scope, roles, Catalog approval, or issuance. After a change to a screen in either portal, also run the **ux** subagent; its suggestions are advice: apply the small ones that belong to the task and offer the rest.
5. Append an entry to the bottom of `description.md`: `## YYYY-MM-DD - <short title>` followed by 2–4 concise bullets (what changed and why, decisions made, how it was verified). Update `docs/design/mvp-architecture-validation.md` when design/boundaries change.
   - **Main design doc, same commit, without being asked.** When a change decides or alters something `docs/design/platform-design-and-tech-stack.md` describes (scope, a product decision, a domain object or lifecycle state, a core flow, a role or security rule, a module, the technology stack, or something it lists as not built that now is), put each piece in the section where a reader would look for it (rewrite the passage that is now wrong; add rows to the existing tables, lists and flows; a new subsection only when no existing one fits, never a catch-all at the end of a section or the document), add or update the row in its §1.5 and move its "Last brought up to date" date. A bug fix, refactoring or UI detail that changes none of these needs no edit. The Word copy is not maintained.
   - **Guides and on-screen help, same pull request.** A change to a user-facing flow (a step, screen, label, button, status or rule a person meets) updates the guide that describes it and the on-screen help or explanatory text on that screen. Brand and platform guides are Markdown files in `collectb-admin-portal/public/guides/`, listed in `src/app/features/help/guides.ts`; they are served without sign-in, so they hold nothing secret. The collector portal has on-screen text only. A change that no guide or help text describes needs no edit; say so in the PR. A missing guide for a new flow is a follow-up card, not a silent gap. A new UI task on the board names the guide it touches, or says none.
6. **Keep the Taskbridge board in step with the work** (`taskbridge` MCP; see the `kanban` skill). For every task you perform, in the same session, not afterwards:
   - Starting: move the task to `in_progress` with `tasks_update` (tasks are pre-assigned, so do not use `tasks_claim`; pass `expect` on the current status). A task still in `backlog` goes to `todo` first.
   - Done and pushed or committed: set `status` to `review`, record `branch_name`, and tick each acceptance criterion you actually verified (`verified`, `verified_by`, `evidence`).
   - After the PR is merged: set `done` and `merge_commit_sha`.
   - Blocked or waiting on an answer: set `blocked` (or the matching `questions_*` status) and say why with `tasks_append_message`.
   - Work not tracked on the board (docs, chores): say so instead of inventing a task. Never mark a task `done` for work that is not merged, and never tick a criterion you did not verify.
   - Mention the board change in the final summary to the user.
7. **Commits and PRs: one commit per task, related tasks share a PR.** Each board task gets its own commit (message names the task id, e.g. `(A-02)`), carrying that task's code, tests, docs and `description.md` entry, so it can be reviewed, reverted and traced to its board card on its own. Tasks that belong together (same epic or module, one building on the other, e.g. A-02 and A-03) go on one branch and one PR with one commit each; unrelated tasks get separate branches and PRs. Never fold two tasks into one commit, and do not stack a PR on another PR's branch (merge order and branch deletion break it; branch from `master`). Each task still moves on the board on its own: `review` as soon as its commit exists, `done` with its own commit or merge SHA once the shared PR is merged. Push, open the PR and merge only when the user asks.
