# Collectb Kanban Task Breakdown

Small, self-contained tasks derived from the prioritized backlog in [mvp-architecture-validation.md](../design/mvp-architecture-validation.md) (P0–P8) and the gaps listed there. Generated 2026-11-24. Machine-readable copies: [kanban-tasks.csv](kanban-tasks.csv) (import into a board) and [kanban-tasks.json](kanban-tasks.json).

**86 tasks:** 9 ready now, 65 blocked by other tasks or decisions, 12 decisions that only a human can make.

## How to use this on an external board

1. Import the CSV. Suggested columns: **Needs decision (human)** · **Blocked** · **Ready** · **In progress** · **In review** · **Done**. The CSV's "Initial column" tells you where each card starts.
2. Cards of type `decision` are for you, not Claude. CLAUDE.md says open product decisions must be asked, never assumed. Answer them in the validation doc (the card says where), then move the dependent cards from Blocked to Ready.
3. When a card's dependencies are all Done and its decisions are answered, move it to Ready. Claude should only pick cards from **Ready**.
4. Keep WIP low: one backend writer at a time per set of files (two cards that touch the same module should not run in parallel). Cards in different modules (for example E4 events and E8 UI) can run in parallel in separate worktrees.
5. Size legend: **S** up to ~2 hours; **M** about half a day; **L** about a day; split further if it grows.

## Prompt to give Claude when it picks a card

> Pick card **<ID>** from docs/backlog/kanban-tasks.md. Read CLAUDE.md and the validation-doc sections the card mentions. Confirm every dependency is Done and every listed decision is answered in the validation doc; if not, stop and tell me. Plan first for anything marked M or L, using the architect subagent for design/boundary questions. Implement in small commits-worth of change, run the test-runner subagent on the relevant suites, review with code-reviewer (and security for auth, scope, roles, Catalog approval, or issuance work), then add the description.md entry. Report what you verified and what you did not.

## Definition of done (applies to every card)

- Acceptance criteria on the card are met and demonstrated by tests, not asserted.
- Module ownership respected: a module writes only its own tables; cross-module work goes through ports and platform-api adapters.
- Schema changes follow the Liquibase rule in CLAUDE.md and are registered in db.changelog-master.xml.
- Backend: targeted tests pass (`./mvnw -pl collectb-platform-api -am test -Dtest=<Class> -Dsurefire.failIfNoSpecifiedTests=false`) plus any security-relevant regression. Portal: `npx ng test --watch=false` and `npm run build`.
- No secrets, keys, or real credentials in code, tests, docs, or logs. MFA behavior never weakened for production.
- A `## YYYY-MM-DD - title` entry with 2–4 bullets appended to description.md; the validation doc updated when design or boundaries change.

## Dependency overview

```text
Decisions D-01..D-12 ─┬─> E5 ADC/ownership ─┬─> E6 Custody ──┐
                      │                     └─> E7 Blockchain ┴─> E8 Vault/verification ─> E11 Continuity
E1 Catalog (CAT-08) ──┘
E4 Events (E-01/E-02) ──> E5 orchestration (A-12) ──> history, notifications (E-06..E-09)
E2 MFA ──> E9 Brand application lifecycle, E10 break-glass role
```

Recommended order: close D-01..D-07 first (they gate the largest block), then E1 and E4 foundations in parallel, then E5, then E6 and E7 in parallel, then E8, E4 read models, and E11.

## E0 Decisions (human)

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| D-01 | Decide edition reservation and serial allocation policy | decision | S | Needs decision (human) | — |
| D-02 | Decide the ADC state machine and naming | decision | S | Needs decision (human) | — |
| D-03 | Decide custody and blockchain provider approach for MVP | decision | S | Needs decision (human) | — |
| D-04 | Decide what is anchored on-chain | decision | S | Needs decision (human) | — |
| D-05 | Decide custody-account-to-wallet cardinality and transfer restrictions | decision | S | Needs decision (human) | — |
| D-06 | Decide who may issue ADCs and the issuance permissions | decision | M | Needs decision (human) | — |
| D-07 | Decide outbox retention, audit/history visibility and notification guarantees | decision | S | Needs decision (human) | — |
| D-08 | Decide whether the Brand Application workflow is in the MVP | decision | S | Needs decision (human) | — |
| D-09 | Decide MFA factor type and step-up rules | decision | S | Needs decision (human) | — |
| D-10 | Decide continuity scope for the MVP | decision | S | Needs decision (human) | — |
| D-11 | Decide the audit event set for the identity milestone | decision | S | Needs decision (human) | — |
| D-12 | Decide where the collector verification UI lives | decision | S | Needs decision (human) | — |

### D-01 — Decide edition reservation and serial allocation policy

**Type:** decision · **Size:** S · **Backlog item:** P0 · **Starts in:** Needs decision (human)  

Choose how edition capacity and serial numbers are allocated under concurrent issuance, and what happens to a reserved serial on cancel/retry/failure. Options: (a) strictly sequential serials, a failed issuance leaves a gap; (b) serial reserved at PENDING_ISSUANCE and released on cancel so it can be reused; (c) serial assigned only at confirmation.

**Acceptance criteria**

- Decision recorded as a numbered answer under "Decisions to close" in docs/design/mvp-architecture-validation.md (decision 1)
- Covers: gap policy, reuse on cancel, who may cancel, edition-size increase after approval (source forbids post-approval increase for editors)

**Hints:** Source default: reserve at PENDING_ISSUANCE, release on ISSUANCE_FAILED cancel, never reuse a confirmed serial.

### D-02 — Decide the ADC state machine and naming

**Type:** decision · **Size:** S · **Backlog item:** P0 · **Starts in:** Needs decision (human)  

Source has two conflicting ADC vocabularies (CREATED/PENDING_MINT/MINTED/ASSIGNED vs PENDING_ISSUANCE/ISSUANCE_FAILED). Pick one ADC state machine, keep mintStatus separate from assetStatus, and align collection review/pause states with the template lifecycle.

**Acceptance criteria**

- Allowed states and transitions written as a table in the validation doc (decisions 2 and 11)
- States for ADC, ownership record, token, wallet, registry entry, passport listed with who may trigger each transition

**Hints:** See "Lifecycle state reference" and Appendix C items 4-5 of the reorganized design doc.

### D-03 — Decide custody and blockchain provider approach for MVP

**Type:** decision · **Size:** S · **Backlog item:** P0 · **Starts in:** Needs decision (human)  

Decide whether the MVP uses real providers (Fireblocks, Polygon testnet) or sandbox adapters only, and the confirmation/finality rule (how many confirmations before an issuance is final).

**Acceptance criteria**

- Decision 3 answered in the validation doc
- Finality rule stated as a number or provider event
- Named test network if any

**Hints:** Recommended: sandbox adapters first (tasks K-03, B-03), real provider adapters later.

### D-04 — Decide what is anchored on-chain

**Type:** decision · **Size:** S · **Backlog item:** P0 · **Starts in:** Needs decision (human)  

Confirm the source default: immutable issuance proof at mint (issuanceHash, initialPassportVersionHash) and later passport versions anchored through registry checkpoints. Decide checkpoint cadence and hash format.

**Acceptance criteria**

- Decision 4 answered
- Hash algorithm and canonical serialization named (e.g. sha256 over canonical JSON)
- Checkpoint cadence named or deferred

**Hints:** Blocks B-06 (contract interface) and A-10 (snapshot hashing).

### D-05 — Decide custody-account-to-wallet cardinality and transfer restrictions

**Type:** decision · **Size:** S · **Backlog item:** P0 · **Starts in:** Needs decision (human)  

Decide how many wallets a collector may have in the MVP and whether transfers are restricted to platform custodial wallets.

**Acceptance criteria**

- Decision 5 answered
- Rule for creating a wallet at first issuance stated

**Hints:** Source default: at least one platform-managed wallet per collector, more later by chain/provider.

### D-06 — Decide who may issue ADCs and the issuance permissions

**Type:** decision · **Size:** M · **Backlog item:** P0 · **Starts in:** Needs decision (human)  

Neither BRAND_EDITOR nor PLATFORM_ADMIN may issue, and no BRAND_ADMIN or issuer permission set exists. Define the issuing role, its adc:* permission keys (RESOURCE:ACTION), whether step-up MFA is required, and whether a second approver is required.

**Acceptance criteria**

- Decisions 6 and 9 answered
- Permission keys listed (e.g. ADC:ISSUE) and which seeded role gets them
- Casing convention for permission keys fixed (Appendix C item 10)

**Hints:** Blocks A-07, A-13.

### D-07 — Decide outbox retention, audit/history visibility and notification guarantees

**Type:** decision · **Size:** S · **Backlog item:** P0 · **Starts in:** Needs decision (human)  

Decide how long outbox rows and events are kept, who sees which timeline events, and the delivery guarantee for notifications (at-least-once with idempotent consumers is the usual choice).

**Acceptance criteria**

- Decision 7 answered
- Visibility matrix: public / collector / brand / support / compliance

### D-08 — Decide whether the Brand Application workflow is in the MVP

**Type:** decision · **Size:** S · **Backlog item:** P1 · **Starts in:** Needs decision (human)  

Today Platform Admins create Brands directly via POST /api/v1/brands. Decide whether the BrandApplication workflow (submit, review, approve, activate) is MVP scope or deferred.

**Acceptance criteria**

- Decision 10 answered
- If in scope: BA-* tasks are unblocked; if deferred: mark them Deferred

**Hints:** Recommendation (2026-11-30, landing-page discussion): collectors and brands share one login (one identity, scoped roles) but get separate entry points. The public site offers two paths, "Collect" and "For brands". The brand path is an application funnel, because brands are never self-service; it leads to the Brand Application and only approved brand users reach the brand portal. If the application stays out of the MVP, the "For brands" path becomes an info/contact page and Platform Admins keep creating Brands directly. Landing and routing after login: send users by role, and let users with both roles choose or remember their last portal.

### D-09 — Decide MFA factor type and step-up rules

**Type:** decision · **Size:** S · **Backlog item:** P1 · **Starts in:** Needs decision (human)  

Real MFA step-up is unimplemented. Choose the factor (TOTP, WebAuthn/passkey, email OTP), how long a step-up stays valid, and which operations require it beyond Catalog review/publish/retire.

**Acceptance criteria**

- Factor chosen
- Validity window chosen
- List of step-up operations (source: template approval, issuance, freeze, recovery, custody changes, role administration)

**Hints:** Unblocks M-01..M-04.

### D-10 — Decide continuity scope for the MVP

**Type:** decision · **Size:** S · **Backlog item:** P3 · **Starts in:** Needs decision (human)  

Decide which continuity commitments become engineering work now (collector/brand export formats, read-only verification mode) and which stay contractual (escrow, step-in rights). Resolve or park TBD-CP-01..06.

**Acceptance criteria**

- Decision 12 answered
- Each TBD-CP item marked decided/parked

### D-11 — Decide the audit event set for the identity milestone

**Type:** decision · **Size:** S · **Backlog item:** P1 · **Starts in:** Needs decision (human)  

Confirm which identity events must be persisted: login, failed login, token issuance, role/permission change, privileged access, access denial, and the fields (actor, actor type, source, timestamp, object, correlation ID).

**Acceptance criteria**

- Decision 13 answered
- Event type names listed

**Hints:** Unblocks E-03.

### D-12 — Decide where the collector verification UI lives

**Type:** decision · **Size:** S · **Backlog item:** P6 · **Starts in:** Needs decision (human)  

The source assumes a Next.js collector portal and Flutter app, but only the Angular admin portal exists. Decide the first collector-facing surface (new Next.js app, a section of the Angular portal, or API-only for now).

**Acceptance criteria**

- Choice recorded
- Repository/module location named
- Entry-point and login routing approach confirmed (see recommendation)

**Hints:** Unblocks R-04. Recommendation (2026-11-30, landing-page discussion): keep one shared login at the authorization server (themable per OAuth client) but give collectors and brands separate entry points and portals. The source design uses Next.js for the public, SEO-friendly, visual collector experience and Angular for brand/admin workflows, so the collector surface should not be folded into the Angular admin portal long term. For the first slice, an API-only or minimal collector page is acceptable if no collector UI is needed yet. Post-login, route by role; users with both collector and brand roles choose or remember their last portal. The collector landing is public marketing with "Collect" and "For brands" paths; the brand path links to the application (see D-08).

## E1 Catalog completion (P1)

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| CAT-01 | IT: template lifecycle rejection paths | test | M | Ready | — |
| CAT-02 | IT: collection lifecycle rejection paths | test | M | Ready | — |
| CAT-03 | IT: MFA-required operations rejected without MFA outside development | test | S | Ready | — |
| CAT-04 | Media storage port with local dev adapter | build | M | Ready | — |
| CAT-05 | Verify checksum and existence when registering media | build | M | Blocked | CAT-04 |
| CAT-06 | S3 + CloudFront adapter behind MediaStoragePort | build | L | Blocked | CAT-04 |
| CAT-07 | Portal: media upload UI | ui | M | Blocked | CAT-05 |
| CAT-08 | IssuabilityPolicy port in Catalog | build | M | Ready | — |

### CAT-01 — IT: template lifecycle rejection paths

**Type:** test · **Size:** M · **Backlog item:** P1 · **Starts in:** Ready  

Add integration tests in collectb-platform-api for illegal template transitions: approve before submit, publish before approve, edit APPROVED/PUBLISHED, withdraw after approval, retire a non-published template, author approving own work.

**Acceptance criteria**

- Each illegal transition returns the documented 4xx and leaves state unchanged
- Tests added to the existing CatalogWorkflowIT or a sibling class
- Run: ./mvnw -pl collectb-platform-api -am test -Dtest=CatalogWorkflowIT -Dsurefire.failIfNoSpecifiedTests=false

**Hints:** collectb-catalog service/CollectibleTemplateService; tests in collectb-platform-api/src/test.

### CAT-02 — IT: collection lifecycle rejection paths

**Type:** test · **Size:** M · **Backlog item:** P1 · **Starts in:** Ready  

Same as CAT-01 for collections: publish with no published template, edit after publish, delete a submitted collection, cross-brand access.

**Acceptance criteria**

- Illegal transitions rejected with correct status
- Cross-brand access returns the existing scope error and leaks no data

### CAT-03 — IT: MFA-required operations rejected without MFA outside development

**Type:** test · **Size:** S · **Backlog item:** P1 · **Starts in:** Ready  

Verify approve/publish/retire are rejected for password-only tokens when collectb.catalog.allow-development-mfa-bypass=false, and startup fails when the bypass is on with prod/production profile.

**Acceptance criteria**

- Tests for both behaviors pass
- No production behavior weakened

**Hints:** Invariant: never weaken MFA for production.

### CAT-04 — Media storage port with local dev adapter

**Type:** build · **Size:** M · **Backlog item:** P1 · **Starts in:** Ready  

Add a MediaStoragePort in collectb-catalog (store/exists/checksum/readUri) so the domain does not depend on S3. Provide a local-filesystem or in-memory dev adapter in collectb-platform-api.

**Acceptance criteria**

- Port in catalog module; adapter in platform-api
- Existing media-reference registration unchanged for callers
- Unit tests for the adapter

**Hints:** Pattern: BrandCatalogPolicy port + adapter.

### CAT-05 — Verify checksum and existence when registering media

**Type:** build · **Size:** M · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** CAT-04  

On media registration, use the port to confirm the object exists and its checksum matches before the reference is accepted. Keep S3/HTTPS references working only through the port.

**Acceptance criteria**

- Mismatched checksum or missing object is rejected with a clear error
- Existing registration IT updated and passing

### CAT-06 — S3 + CloudFront adapter behind MediaStoragePort

**Type:** build · **Size:** L · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** CAT-04  

Implement an S3 adapter with presigned upload URLs and a CloudFront delivery URL, selected by configuration, disabled by default in development.

**Acceptance criteria**

- Config properties documented
- No AWS credentials in code, tests, or docs
- Adapter unit-tested with a mock client

**Hints:** Do not add real credentials; use environment configuration.

### CAT-07 — Portal: media upload UI

**Type:** ui · **Size:** M · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** CAT-05  

Replace the register-by-URL-only flow in the Angular portal with a file picker that uploads through the new endpoint, showing progress and validation errors.

**Acceptance criteria**

- npm run build and npx ng test --watch=false pass
- Uses existing PrimeNG components

**Hints:** collectb-admin-portal/src/app/features

### CAT-08 — IssuabilityPolicy port in Catalog

**Type:** build · **Size:** M · **Backlog item:** P3 · **Starts in:** Ready  

Add a catalog-side port (e.g. CatalogIssuanceValidator) that, given a template id, returns the template if it is PUBLISHED, its collection is PUBLISHED, and edition capacity exists, else a typed rejection. No ADC knowledge in Catalog.

**Acceptance criteria**

- Port + service implementation + unit tests
- Distinguishes NotFound / NotPublished / CapacityExhausted

**Hints:** Consumed by A-06.

## E2 MFA step-up

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| M-01 | Credential model for MFA factor enrollment | build | M | Blocked | D-09 |
| M-02 | Step-up challenge issues MFA-strength token | build | L | Blocked | M-01, D-09 |
| M-03 | Portal step-up prompt | ui | M | Blocked | M-02, D-09 |
| M-04 | Extend step-up to other privileged operations | build | M | Blocked | M-02, D-09 |

### M-01 — Credential model for MFA factor enrollment

**Type:** build · **Size:** M · **Backlog item:** P1 · **Starts in:** Blocked  
**Needs decisions:** D-09  

Using the IDENTITY_CREDENTIAL MFA_FACTOR type, add enrollment and verification of the chosen factor in collectb-identity (secrets stored via approved encryption, never plaintext).

**Acceptance criteria**

- Enrollment and verify endpoints with tests
- No secret appears in logs or tokens

### M-02 — Step-up challenge issues MFA-strength token

**Type:** build · **Size:** L · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** M-01  
**Needs decisions:** D-09  

Add a step-up endpoint producing an access token with authentication strength mfa or mfa_pwd for the configured window, so Catalog checks pass without the development bypass.

**Acceptance criteria**

- Catalog approve/publish/retire succeed with the step-up token and fail without it
- Auth strength claim documented

**Hints:** security subagent review required.

### M-03 — Portal step-up prompt

**Type:** ui · **Size:** M · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** M-02  
**Needs decisions:** D-09  

When the API rejects an operation for insufficient authentication strength, prompt the user to complete step-up and retry.

**Acceptance criteria**

- Works for approve/publish/retire
- Build and unit tests pass

### M-04 — Extend step-up to other privileged operations

**Type:** build · **Size:** M · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** M-02  
**Needs decisions:** D-09  

Apply the step-up requirement to the operations chosen in D-09 (role administration, brand activation/suspension/revocation, service accounts).

**Acceptance criteria**

- Each operation tested with and without step-up

## E3 Collector follow-ups (P2)

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| COL-01 | Sync collector status from Identity account status | build | M | Ready | — |
| COL-02 | Admin status-change endpoint for collectors | build | M | Blocked | COL-01 |
| COL-03 | Create profiles for users granted COLLECTOR later | build | S | Ready | — |

### COL-01 — Sync collector status from Identity account status

**Type:** build · **Size:** M · **Backlog item:** P2 · **Starts in:** Ready  

Currently collector.account_status is derived once and never synced. Add an Identity-to-Collector port/adapter (platform-api) so suspending or disabling a user suspends the collector profile and reactivation restores it.

**Acceptance criteria**

- Mapping documented: ACTIVE->ACTIVE, DELETED->CLOSED, others->SUSPENDED
- IT proves a suspended user is not eligible
- Eligibility port result stays point-in-time

**Hints:** Pattern: CollectorRegistrationPort.

### COL-02 — Admin status-change endpoint for collectors

**Type:** build · **Size:** M · **Backlog item:** P2 · **Starts in:** Blocked  
**Depends on:** COL-01  

Add an admin endpoint to suspend/reinstate/close a collector with a reason, permission-checked and audited.

**Acceptance criteria**

- Permission key follows RESOURCE:ACTION
- Tests for allowed and forbidden callers

### COL-03 — Create profiles for users granted COLLECTOR later

**Type:** build · **Size:** S · **Backlog item:** P2 · **Starts in:** Ready  

Users given the COLLECTOR role after registration get no profile today. Decide with the user if this should auto-create; if yes, implement in the role-assignment path.

**Acceptance criteria**

- Behavior confirmed with the product owner before coding
- IT covers the chosen behavior

**Hints:** Open product question: ask, do not assume.

## E4 Events, audit, history, notification (P7 foundations)

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| E-01 | Transactional outbox table and writer | build | M | Blocked | D-07 |
| E-02 | In-process outbox publisher with idempotent consumers | build | M | Blocked | E-01, D-07 |
| E-03 | Audit module skeleton and persistence | build | M | Blocked | E-01, D-11 |
| E-04 | Persist identity audit events | build | M | Blocked | E-03, D-11 |
| E-05 | Audit read API for administrators | build | M | Blocked | E-03, D-11 |
| E-06 | History module skeleton and ADC timeline projection | build | L | Blocked | E-02, A-12, D-07 |
| E-07 | Timeline API with visibility filtering | build | M | Blocked | E-06, D-07 |
| E-08 | Notification module skeleton with in-app/log channel | build | M | Blocked | E-02 |
| E-09 | Notify collector and brand on confirmed issuance | build | S | Blocked | E-08, A-12 |

### E-01 — Transactional outbox table and writer

**Type:** build · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Needs decisions:** D-07  

Add an outbox table (Liquibase) and a writer service usable inside a domain transaction, with event id, type, aggregate id, payload, correlation id, created_at, published_at.

**Acceptance criteria**

- Event written atomically with domain change (test with rollback)
- Event type names versioned

**Hints:** Lives in collectb-platform-api or a small shared module; no cross-module repository access.

### E-02 — In-process outbox publisher with idempotent consumers

**Type:** build · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** E-01  
**Needs decisions:** D-07  

Poll unpublished outbox rows, dispatch to registered consumers, mark published, retry on failure. Consumers must be idempotent by event id.

**Acceptance criteria**

- Duplicate delivery does not duplicate effects (test)
- Failure leaves row unpublished

**Hints:** Kafka stays a later transport behind the same contract.

### E-03 — Audit module skeleton and persistence

**Type:** build · **Size:** M · **Backlog item:** P7 · **Starts in:** Blocked  
**Depends on:** E-01  
**Needs decisions:** D-11  

Create collectb-audit module with audit_event table (actor, actor type, action, object type/id, source, correlation id, timestamp, before/after) and an append-only writer; no update/delete API.

**Acceptance criteria**

- Immutability enforced in code (no update/delete methods)
- Module follows package convention

### E-04 — Persist identity audit events

**Type:** build · **Size:** M · **Backlog item:** P7 · **Starts in:** Blocked  
**Depends on:** E-03  
**Needs decisions:** D-11  

Emit audit events for login, failed login, token issuance, role/permission changes, privileged access, and access denial (including cross-brand denial).

**Acceptance criteria**

- IT proves a cross-brand denial writes an audit row
- Sensitive data never stored in payload

**Hints:** security subagent review required.

### E-05 — Audit read API for administrators

**Type:** build · **Size:** M · **Backlog item:** P7 · **Starts in:** Blocked  
**Depends on:** E-03  
**Needs decisions:** D-11  

Read-only API with filters (actor, object, time) restricted to AUDIT_EVENT:READ, with data minimization of collector personal data.

**Acceptance criteria**

- Permission and scope tests
- Pagination

### E-06 — History module skeleton and ADC timeline projection

**Type:** build · **Size:** L · **Backlog item:** P7 · **Starts in:** Blocked  
**Depends on:** E-02, A-12  
**Needs decisions:** D-07  

Create collectb-history with a history_event projection fed from outbox events, supporting ADC and collector timelines. It is a read model, never the system of record.

**Acceptance criteria**

- Projection rebuildable from events
- Idempotent per event id

### E-07 — Timeline API with visibility filtering

**Type:** build · **Size:** M · **Backlog item:** P7 · **Starts in:** Blocked  
**Depends on:** E-06  
**Needs decisions:** D-07  

Serve timelines with visibilityScope applied at read time (public, collector, brand, support, compliance).

**Acceptance criteria**

- Tests for each role seeing only allowed events

### E-08 — Notification module skeleton with in-app/log channel

**Type:** build · **Size:** M · **Backlog item:** P7 · **Starts in:** Blocked  
**Depends on:** E-02  

Create collectb-notification consuming confirmed events and delivering via a pluggable channel; start with in-app records plus a log channel.

**Acceptance criteria**

- A failed delivery never changes business state
- Idempotent per event id

### E-09 — Notify collector and brand on confirmed issuance

**Type:** build · **Size:** S · **Backlog item:** P7 · **Starts in:** Blocked  
**Depends on:** E-08, A-12  

Consume the IssuanceConfirmed event to notify collector and brand.

**Acceptance criteria**

- Notification created only after confirmation, not at submission

## E5 ADC and ownership (P3)

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| A-01 | Create collectb-adc module skeleton | build | S | Blocked | D-02 |
| A-02 | Schema: adc and edition counter tables | build | M | Blocked | A-01, D-01, D-02 |
| A-03 | ADC entity, status enums and transition guard | build | M | Blocked | A-02 |
| A-04 | Concurrency-safe serial allocation service | build | L | Blocked | A-02, D-01 |
| A-05 | Issuance request table with idempotency key | build | M | Blocked | A-02 |
| A-06 | Adapter: validate template is issuable | build | S | Blocked | CAT-08, A-01 |
| A-07 | Adapter: validate brand authority to issue | build | M | Blocked | A-01, D-06 |
| A-08 | Collector eligibility check inside the issuance transaction | build | S | Blocked | A-01 |
| A-09 | OwnershipRecord entity and ledger service | build | M | Blocked | A-03 |
| A-10 | Digital passport and immutable version creation | build | L | Blocked | A-03, D-04 |
| A-11 | RegistryEntry creation at issuance | build | S | Blocked | A-03 |
| A-12 | Issuance orchestration with pending/failed/confirmed states | build | L | Blocked | A-04, A-05, A-06, A-07, A-08, A-09, A-10, A-11, E-01 |
| A-13 | Issuance REST API | build | M | Blocked | A-12, D-06 |
| A-14 | IT suite for issuance | test | M | Blocked | A-13 |
| A-15 | Portal: issue ADC and view issuance status | ui | L | Blocked | A-13 |

### A-01 — Create collectb-adc module skeleton

**Type:** build · **Size:** S · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** D-02  

Add the Maven module (package com.example.collectb.adc.{entity,model,repository,service,web}), register it in the reactor pom and as a dependency of collectb-platform-api. No behavior yet.

**Acceptance criteria**

- ./mvnw -q compile and install pass
- Module owns only its own tables

**Hints:** Mirror collectb-collector structure.

### A-02 — Schema: adc and edition counter tables

**Type:** build · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-01, D-01, D-02  

Liquibase changeset (follow the Liquibase rule in CLAUDE.md) for adc (id, template ref, serial, status, mint status, timestamps, version) with unique(template_id, serial) and an edition counter or equivalent allocation structure.

**Acceptance criteria**

- Registered in db.changelog-master.xml
- Unique constraint proves no duplicate serial

### A-03 — ADC entity, status enums and transition guard

**Type:** build · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-02  

Entity + model enums per D-02 with a single transition method that rejects illegal moves.

**Acceptance criteria**

- Unit tests for every allowed and forbidden transition

### A-04 — Concurrency-safe serial allocation service

**Type:** build · **Size:** L · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-02, D-01  

Allocate the next serial per template under concurrent issuance, respecting edition size and the D-01 policy.

**Acceptance criteria**

- Concurrency IT (many threads, capacity N) yields exactly N unique serials and rejects the rest
- No lock held across external calls

**Hints:** Testcontainers PostgreSQL.

### A-05 — Issuance request table with idempotency key

**Type:** build · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-02  

issuance (id, idempotency_key unique per brand/actor, request fingerprint, status, adc ref, failure reason) so a retried key returns the existing result.

**Acceptance criteria**

- Same key + same payload returns same issuance
- Same key + different payload is rejected

### A-06 — Adapter: validate template is issuable

**Type:** build · **Size:** S · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** CAT-08, A-01  

In collectb-platform-api implement the ADC-side port using the Catalog issuance validator, mirroring BrandCatalogPolicyAdapter.

**Acceptance criteria**

- Draft/unpublished template cannot be issued (IT)

### A-07 — Adapter: validate brand authority to issue

**Type:** build · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-01, D-06  

Check scoped permission and that the brand licenseStatus is ACTIVE, via a port implemented in platform-api.

**Acceptance criteria**

- Cross-brand issuance denied
- Suspended brand denied
- Tests for each

**Hints:** security subagent review required.

### A-08 — Collector eligibility check inside the issuance transaction

**Type:** build · **Size:** S · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-01  

Call CollectorEligibilityPolicy and re-check inside the issuance transaction; distinguish NotFound from Ineligible.

**Acceptance criteria**

- Ineligible and unknown collectors rejected with distinct errors

### A-09 — OwnershipRecord entity and ledger service

**Type:** build · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-03  

Append-only ownership intervals (validFrom/validTo, acquisition type, status). Exactly one active record per ADC; never overwritten on transfer.

**Acceptance criteria**

- DB constraint or test proves a single active owner
- Ledger only closes and appends

### A-10 — Digital passport and immutable version creation

**Type:** build · **Size:** L · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-03, D-04  

DigitalPassport row pointing at append-only DigitalPassportVersion rows; canonical snapshot serialization and sha256 hash; no update/delete on versions.

**Acceptance criteria**

- Changing passport creates a new version with a new hash
- Attempt to modify a version is impossible via the API

**Hints:** Snapshot storage uses the media storage port or a stub.

### A-11 — RegistryEntry creation at issuance

**Type:** build · **Size:** S · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-03  

One registry entry per ADC with authenticityHash and registration status.

**Acceptance criteria**

- 1:1 constraint enforced

### A-12 — Issuance orchestration with pending/failed/confirmed states

**Type:** build · **Size:** L · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-04, A-05, A-06, A-07, A-08, A-09, A-10, A-11, E-01  

Command service: validate, persist ADC as PENDING_ISSUANCE, create initial ownership/passport/registry state, call custody and blockchain ports (fakes at first), finalize on confirmation, ISSUANCE_FAILED with retry/cancel, emit outbox events. Provider submission accepted is never final.

**Acceptance criteria**

- Full happy path and failure/retry/cancel tests with fake ports
- Idempotent replays safe
- Events written via the outbox

**Hints:** architect subagent review required.

### A-13 — Issuance REST API

**Type:** build · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-12, D-06  

POST issuance with Idempotency-Key header, GET issuance status; records for request/response in web/.

**Acceptance criteria**

- Permission and scope tests
- Pending vs issued vs failed visible to the caller

### A-14 — IT suite for issuance

**Type:** test · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-13  

End-to-end ITs: duplicate key, concurrent issuance at capacity, unpublished template, ineligible collector, provider failure, cross-brand denial.

**Acceptance criteria**

- All pass with ./mvnw -pl collectb-platform-api -am test -Dtest=IssuanceIT

### A-15 — Portal: issue ADC and view issuance status

**Type:** ui · **Size:** L · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** A-13  

Brand portal screen to issue a template to a collector and watch pending/confirmed/failed status with retry/cancel.

**Acceptance criteria**

- Build and unit tests pass

## E6 Custody (P4)

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| K-01 | Create collectb-custody module and CustodyPort | build | M | Blocked | D-03, D-05 |
| K-02 | Schema: custody_account and custodial_wallet | build | M | Blocked | K-01 |
| K-03 | Sandbox custody adapter | build | M | Blocked | K-02 |
| K-04 | Idempotent resolve-or-create wallet service | build | M | Blocked | K-03 |
| K-05 | Wallet status transitions with freeze and recovery hooks | build | M | Blocked | K-04 |
| K-06 | Test: provider failure is recoverable and leaks no key material | test | S | Blocked | K-04 |
| K-07 | Wire custody into issuance | build | S | Blocked | K-04, A-12 |

### K-01 — Create collectb-custody module and CustodyPort

**Type:** build · **Size:** M · **Backlog item:** P4 · **Starts in:** Blocked  
**Depends on:** D-03, D-05  

Module skeleton and the port: resolveOrCreateWallet(collectorId, idempotencyKey), wallet status, freeze/recovery hooks.

**Acceptance criteria**

- No provider types leak through the port

### K-02 — Schema: custody_account and custodial_wallet

**Type:** build · **Size:** M · **Backlog item:** P4 · **Starts in:** Blocked  
**Depends on:** K-01  

Tables with provider reference, non-secret wallet address, status, version. No key material columns.

**Acceptance criteria**

- Liquibase registered; wallet status check constraint

### K-03 — Sandbox custody adapter

**Type:** build · **Size:** M · **Backlog item:** P4 · **Starts in:** Blocked  
**Depends on:** K-02  

Deterministic fake provider that returns wallet references and can simulate failure and slowness.

**Acceptance criteria**

- Configurable failure injection
- Disabled in production profile

### K-04 — Idempotent resolve-or-create wallet service

**Type:** build · **Size:** M · **Backlog item:** P4 · **Starts in:** Blocked  
**Depends on:** K-03  

Concurrent first-issuance calls for one collector create exactly one wallet.

**Acceptance criteria**

- Concurrency test

### K-05 — Wallet status transitions with freeze and recovery hooks

**Type:** build · **Size:** M · **Backlog item:** P4 · **Starts in:** Blocked  
**Depends on:** K-04  

CREATED, ACTIVE, SUSPENDED, RECOVERY_PENDING, CLOSED with guarded transitions and audit events; hooks only.

**Acceptance criteria**

- Illegal transitions rejected

### K-06 — Test: provider failure is recoverable and leaks no key material

**Type:** test · **Size:** S · **Backlog item:** P4 · **Starts in:** Blocked  
**Depends on:** K-04  

Inject provider failures; assert retry works and no response, log, or event contains secrets.

**Acceptance criteria**

- Log/response assertions pass

**Hints:** security subagent review required.

### K-07 — Wire custody into issuance

**Type:** build · **Size:** S · **Backlog item:** P4 · **Starts in:** Blocked  
**Depends on:** K-04, A-12  

Replace the fake custody port in A-12 with the custody module.

**Acceptance criteria**

- Issuance IT passes with the sandbox adapter

## E7 Blockchain (P5)

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| B-01 | Create collectb-blockchain module and BlockchainPort | build | M | Blocked | D-03 |
| B-02 | Schema: blockchain_token and blockchain_event | build | M | Blocked | B-01 |
| B-03 | Sandbox chain adapter with delayed confirmation | build | M | Blocked | B-02 |
| B-04 | Submit mint with persisted intent | build | M | Blocked | B-03 |
| B-05 | Reconciliation job | build | L | Blocked | B-04, D-03 |
| B-06 | ERC-721 contract interface and anchor spec | docs | M | Blocked | D-04 |
| B-07 | Wire blockchain into issuance | build | M | Blocked | B-05, A-12 |
| B-08 | Polygon testnet adapter (Web3j) | build | L | Blocked | B-06, D-03 |
| B-09 | Registry checkpoint creation (batch root hash) | build | L | Blocked | B-06, A-10, D-04 |

### B-01 — Create collectb-blockchain module and BlockchainPort

**Type:** build · **Size:** M · **Backlog item:** P5 · **Starts in:** Blocked  
**Depends on:** D-03  

Port: submitMint(adcId, wallet, issuanceHash, passportHash, idempotencyKey), getStatus, observed events. Module skeleton.

**Acceptance criteria**

- Port documented; no provider types in signatures

### B-02 — Schema: blockchain_token and blockchain_event

**Type:** build · **Size:** M · **Backlog item:** P5 · **Starts in:** Blocked  
**Depends on:** B-01  

Tables with contract address, token id, chain, owner wallet mirror, mint tx hash, token status, lastReconciledAt; events keyed by tx hash + log index.

**Acceptance criteria**

- Unique(tx_hash, log_index)

### B-03 — Sandbox chain adapter with delayed confirmation

**Type:** build · **Size:** M · **Backlog item:** P5 · **Starts in:** Blocked  
**Depends on:** B-02  

Simulated chain that confirms after a delay and can fail, replay, or reorder events.

**Acceptance criteria**

- Deterministic modes for tests

### B-04 — Submit mint with persisted intent

**Type:** build · **Size:** M · **Backlog item:** P5 · **Starts in:** Blocked  
**Depends on:** B-03  

Persist the submission intent before calling the provider; idempotent by key; ambiguous outcomes stay pending.

**Acceptance criteria**

- Crash-after-submit test leaves a reconcilable pending record

### B-05 — Reconciliation job

**Type:** build · **Size:** L · **Backlog item:** P5 · **Starts in:** Blocked  
**Depends on:** B-04  
**Needs decisions:** D-03  

Periodically compare internal mint records against observed events; confirm, fail, or flag mismatches; update lastReconciledAt.

**Acceptance criteria**

- Replayed/duplicate events are safe
- Mismatch is flagged, not silently fixed

### B-06 — ERC-721 contract interface and anchor spec

**Type:** docs · **Size:** M · **Backlog item:** P5 · **Starts in:** Blocked  
**Depends on:** D-04  

Write the minimal Solidity interface/spec and a doc stating exactly what is stored on-chain (contract, token id, owner, issuance and initial passport hashes, checkpoint events). No contract deployment.

**Acceptance criteria**

- Spec committed under docs/design
- Reviewed by the user before any deployment task

### B-07 — Wire blockchain into issuance

**Type:** build · **Size:** M · **Backlog item:** P5 · **Starts in:** Blocked  
**Depends on:** B-05, A-12  

Issuance stays PENDING_ISSUANCE until verified confirmation; then token reference and ownership are finalized.

**Acceptance criteria**

- IT: no ISSUED state before confirmation

### B-08 — Polygon testnet adapter (Web3j)

**Type:** build · **Size:** L · **Backlog item:** P5 · **Starts in:** Blocked  
**Depends on:** B-06, D-03  

Real adapter behind BlockchainPort for a test network, config-driven, no keys in repo.

**Acceptance criteria**

- Disabled by default
- Manual test instructions in docs

**Hints:** Do not use mainnet or real keys.

### B-09 — Registry checkpoint creation (batch root hash)

**Type:** build · **Size:** L · **Backlog item:** P5 · **Starts in:** Blocked  
**Depends on:** B-06, A-10  
**Needs decisions:** D-04  

Batch passport version hashes into a root hash, store RegistryCheckpoint, and (via the port) anchor it.

**Acceptance criteria**

- Verification proves a version is included in a checkpoint

## E8 Vault and verification (P6)

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| R-01 | Collector Vault list API | build | M | Blocked | A-09 |
| R-02 | ADC verification view | build | L | Blocked | B-07, A-10 |
| R-03 | Public verification endpoint without platform login | build | M | Blocked | R-02, D-10 |
| R-04 | Collector-facing UI for Vault and verification | ui | L | Blocked | R-01, R-02, D-12 |

### R-01 — Collector Vault list API

**Type:** build · **Size:** M · **Backlog item:** P6 · **Starts in:** Blocked  
**Depends on:** A-09  

GET my ADCs (VaultItem read model from the ownership ledger), paginated, collector sees only their own.

**Acceptance criteria**

- Access-control tests incl. another collector and an admin

### R-02 — ADC verification view

**Type:** build · **Size:** L · **Backlog item:** P6 · **Starts in:** Blocked  
**Depends on:** B-07, A-10  

Combine ADC, current ownership, passport, registry, and chain proof into one response with distinct authentic / ownership / provenance indicators and pending / stale / unavailable proof states.

**Acceptance criteria**

- Missing proof is never shown as success
- Freshness timestamp present

### R-03 — Public verification endpoint without platform login

**Type:** build · **Size:** M · **Backlog item:** P6 · **Starts in:** Blocked  
**Depends on:** R-02  
**Needs decisions:** D-10  

Read-only verification by contract address + token id that works without collector data exposure.

**Acceptance criteria**

- No personal data in response

**Hints:** Supports the continuity survival mode.

### R-04 — Collector-facing UI for Vault and verification

**Type:** ui · **Size:** L · **Backlog item:** P6 · **Starts in:** Blocked  
**Depends on:** R-01, R-02, D-12  

First collector surface per D-12 showing the Vault and an ADC verification page.

**Acceptance criteria**

- Build and unit tests pass

## E9 Brand application (if in MVP)

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| BA-01 | Schema and entity for BrandApplication | build | M | Blocked | D-08 |
| BA-02 | Application lifecycle service | build | M | Blocked | BA-01 |
| BA-03 | BRAND_APPLICATION permissions and role grants | build | S | Blocked | BA-02 |
| BA-04 | Application REST API | build | M | Blocked | BA-03 |
| BA-05 | Portal screens for applications | ui | L | Blocked | BA-04 |
| BA-06 | Brand suspend / reinstate / revoke | build | M | Blocked | BA-02 |

### BA-01 — Schema and entity for BrandApplication

**Type:** build · **Size:** M · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** D-08  

Tables for application, evidence references, and decision history; separate from Brand.

**Acceptance criteria**

- Liquibase registered

### BA-02 — Application lifecycle service

**Type:** build · **Size:** M · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** BA-01  

DRAFT, SUBMITTED, UNDER_REVIEW, APPROVED, REJECTED, BRAND_CREATED with guarded transitions and decision history; approval creates the Brand (reusing the existing Brand service).

**Acceptance criteria**

- Unit tests for each transition
- Only approved applications create a Brand

### BA-03 — BRAND_APPLICATION permissions and role grants

**Type:** build · **Size:** S · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** BA-02  

Seed BRAND_APPLICATION:READ/REVIEW/REQUEST_INFORMATION/APPROVE/REJECT for the platform admin role per the source spec.

**Acceptance criteria**

- Seed test; no collector or brand role gets them

### BA-04 — Application REST API

**Type:** build · **Size:** M · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** BA-03  

Submit (any authenticated user), view own, review/approve/reject (platform admin).

**Acceptance criteria**

- Authorization tests

### BA-05 — Portal screens for applications

**Type:** ui · **Size:** L · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** BA-04  

Submit form and admin review queue.

**Acceptance criteria**

- Build and unit tests pass

### BA-06 — Brand suspend / reinstate / revoke

**Type:** build · **Size:** M · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** BA-02  

Lifecycle actions with required reason, MFA step-up, and enforcement through BrandCatalogPolicy (suspended brands cannot create/publish).

**Acceptance criteria**

- IT: suspended brand blocked in Catalog

## E10 Platform roles

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| PR-01 | Seed separation-of-duties platform roles | build | M | Ready | — |
| PR-02 | Break-glass PLATFORM_SUPER_ADMIN | build | L | Blocked | PR-01, M-02 |

### PR-01 — Seed separation-of-duties platform roles

**Type:** build · **Size:** M · **Backlog item:** P1 · **Starts in:** Ready  

Add PLATFORM_SECURITY_ADMIN, PLATFORM_COMPLIANCE_ADMIN, PLATFORM_OPERATIONS_ADMIN, PLATFORM_ASSET_OPERATOR with the permission sets in the source spec; permission catalog stays version-controlled in changesets.

**Acceptance criteria**

- Seed present
- PLATFORM_ADMIN still lacks the excluded permissions (test)

**Hints:** Ask the user for the exact permission matrix if unclear.

### PR-02 — Break-glass PLATFORM_SUPER_ADMIN

**Type:** build · **Size:** L · **Backlog item:** P1 · **Starts in:** Blocked  
**Depends on:** PR-01, M-02  

Time-limited activation, MFA, independent approval, immutable audit, automatic expiry.

**Acceptance criteria**

- Expiry and approval enforced by tests

**Hints:** security subagent review required.

## E11 Continuity (P8)

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| X-01 | Collector export (ADCs, ownership, passports, token refs, provenance) | build | L | Blocked | D-10, R-02 |
| X-02 | Brand export (collections, templates, registry, issuance history, passports, audit evidence) | build | L | Blocked | D-10, E-03 |
| X-03 | Read-only verification mode flag | build | M | Blocked | D-10, R-03 |
| X-04 | Continuity runbook | docs | M | Blocked | D-10 |

### X-01 — Collector export (ADCs, ownership, passports, token refs, provenance)

**Type:** build · **Size:** L · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** D-10, R-02  

Documented JSON export for the authenticated collector.

**Acceptance criteria**

- Schema documented
- Only own data

### X-02 — Brand export (collections, templates, registry, issuance history, passports, audit evidence)

**Type:** build · **Size:** L · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** D-10, E-03  

Documented export for brand admins, scoped to their brand.

**Acceptance criteria**

- Cross-brand data excluded (test)

### X-03 — Read-only verification mode flag

**Type:** build · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** D-10, R-03  

Configuration that disables minting, trading, and admin writes while keeping verification and exports available.

**Acceptance criteria**

- IT with flag on: writes rejected, reads work

### X-04 — Continuity runbook

**Type:** docs · **Size:** M · **Backlog item:** P3 · **Starts in:** Blocked  
**Depends on:** D-10  

Document recovery, export, and successor-operator procedures and the TBD-CP decisions.

**Acceptance criteria**

- Committed under docs

## E12 Quality and operations

| ID | Title | Type | Size | Starts in | Depends on |
|---|---|---|---|---|---|
| Q-01 | Business metrics for issuance | build | M | Blocked | A-12 |
| Q-02 | Resolve design-doc inconsistencies list | docs | M | Blocked | D-02 |
| Q-03 | Update validation doc after each epic | docs | S | Ready | — |

### Q-01 — Business metrics for issuance

**Type:** build · **Size:** M · **Backlog item:** P5 · **Starts in:** Blocked  
**Depends on:** A-12  

Micrometer metrics: issuance rate, failures, pending age, wallet operations, brand activity.

**Acceptance criteria**

- Metrics visible at the actuator endpoint

### Q-02 — Resolve design-doc inconsistencies list

**Type:** docs · **Size:** M · **Backlog item:** P0 · **Starts in:** Blocked  
**Depends on:** D-02  

Work through Appendix C of the reorganized design doc, update the design doc and the .docx source with the decisions made.

**Acceptance criteria**

- Each of the 12 items marked resolved or consciously deferred

### Q-03 — Update validation doc after each epic

**Type:** docs · **Size:** S · **Backlog item:** P0 · **Starts in:** Ready  

Recurring: update the backlog statuses, implementation gaps and description.md after each completed epic.

**Acceptance criteria**

- No stale statements about what is built

