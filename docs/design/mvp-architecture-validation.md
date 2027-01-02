# MVP Domain and Architecture Validation

**Status:** Working design for review  
**Source:** the main design, [platform-design-and-tech-stack.md](platform-design-and-tech-stack.md) (also `Collectable Platform Design & Tech Stack.docx`), whose field-level tables, brand onboarding, continuity, and lifecycle material are summarized below. The earlier flat version is kept as [platform-design-and-tech-stack-old.md](platform-design-and-tech-stack-old.md); section numbers quoted from the original (2.3, 2.5–2.17) refer to that version  
**Purpose:** Validate the MVP domain model, module boundaries, deployment shape, and core flows before adding the next domain schemas or APIs.  
**Last reviewed:** 2026-11-24 against the reorganized source and the current code

**How to read this document.** Parts 1–2 state the constraints and the target domain. Part 3 carries source requirements that earlier drafts of this review omitted. Part 4 is the target architecture and flows. Part 5 is what must be decided and built, with traceability to the MVP capabilities. Part 6 records what actually exists. Whenever a statement describes the *source design* rather than the code, it says so; implemented behavior is only claimed in Part 6 and in the module table.

## Contents

1. [Design constraints](#design-constraints-from-the-source) · [High-level domain model](#high-level-domain-model) · [Domain terminology](#domain-terminology)
2. [Brand onboarding](#brand-onboarding-and-approval) · [Blockchain anchoring and passport](#blockchain-anchoring-and-digital-passport-model) · [Lifecycle states](#lifecycle-state-reference) · [History visibility](#history-and-timeline-visibility)
3. [Authorization requirements](#authorization-requirements-carried-from-the-source) · [Continuity](#platform-continuity-requirements) · [Technology alignment](#technology-stack-alignment)
4. [Module boundaries](#module-boundaries-and-deployment) · [Sequence flows](#main-sequence-flows) · [Pack purchase (E13)](#pack-purchase-epic-e13)
5. [Decisions](#decisions-to-close-before-databaseapi-implementation) · [Backlog](#prioritized-mvp-implementation-backlog) · [MVP capability traceability](#mvp-capability-traceability)
6. [Current implementation gaps](#current-implementation-gaps) · [Implemented behavior notes](#implemented-behavior-notes-identity-and-users)

## Design constraints from the source

- Deliver a modular monolith with clear bounded contexts; do not begin with a fleet of business microservices.
- Keep Collector and ADC separate: Collector owns the person/account and eligibility; ADC owns the issued asset and lifecycle.
- Treat the ADC as the business asset. Collections/templates define products; the blockchain token is proof, not the full collectible.
- Keep rich metadata, passport snapshots, registry records, custody mapping, and history off-chain. Use the blockchain for independently verifiable issuance, authenticity, ownership, and provenance proof.
- Model a Digital Passport as a current profile backed by immutable, versioned snapshots.
- Make issuance idempotent and asynchronous across custody/blockchain boundaries, with pending/failure states, reconciliation, and audit history.
- Defer marketplace, auctions, complex trading, AI recommendations, multi-chain support, and advanced fraud detection until core issuance, custody, ownership, verification, and registry flows work. The owner has since asked for two narrow exceptions (2026-12-27): sending a card for free, which is decided and in scope, and bidding for one, which is in scope with test payments only: [collector-trading.md](collector-trading.md).
- Only a Brand with an ACTIVE license may create or publish collections, issue ADCs, register passports, or mint; Brand creation follows an approved application, never open self-service (see "Brand onboarding and approval").
- Design so ownership, verification, and exports survive the operator: collector assets are segregated from company assets and verification must work without the commercial platform (see "Platform continuity requirements").

## High-level domain model

```mermaid
erDiagram
    PLATFORM_USER ||--o| COLLECTOR : "may have profile"
    BRAND ||--o{ COLLECTION : owns
    COLLECTION ||--o{ COLLECTIBLE_TEMPLATE : defines
    MEDIA_ASSET o|--o{ COLLECTIBLE_TEMPLATE : illustrates
    COLLECTIBLE_TEMPLATE ||--o{ ADC : "blueprint for"
    COLLECTOR ||--o{ ADC : "beneficially owns"
    ADC ||--o{ OWNERSHIP_RECORD : records
    ADC ||--o| DIGITAL_PASSPORT : has
    DIGITAL_PASSPORT ||--|{ PASSPORT_VERSION : versions
    BRAND_APPLICATION ||--o| BRAND : "approval creates"
    ADC ||--|| REGISTRY_ENTRY : registered_as
    REGISTRY_ENTRY ||--o{ REGISTRY_CHECKPOINT : "anchored by"
    REGISTRY_CHECKPOINT o|--o{ PASSPORT_VERSION : anchors
    ADC ||--o| BLOCKCHAIN_TOKEN : proven_by
    BLOCKCHAIN_TOKEN ||--o{ BLOCKCHAIN_EVENT : observed
    OWNERSHIP_RECORD ||--o| VAULT_ITEM : "presented as"
    COLLECTOR ||--o{ CUSTODY_ACCOUNT : uses
    CUSTODY_ACCOUNT ||--o{ CUSTODIAL_WALLET : maps_to
    CUSTODIAL_WALLET ||--o{ BLOCKCHAIN_TOKEN : holds
    ADC ||--o{ HISTORY_EVENT : timeline
    PLATFORM_USER ||--o{ AUDIT_EVENT : acts
```

The diagram is conceptual, not a finalized relational schema. In particular, custody-account cardinality, token lifecycle cardinality, and the precise relationship between a registry entry and a passport version still require policy decisions. `BRAND_APPLICATION`, `REGISTRY_CHECKPOINT`, `BLOCKCHAIN_EVENT` and `VAULT_ITEM` come from the source's supporting objects; `VAULT_ITEM` is a collector-facing read model, never the ownership authority. Marketplace listing, transaction, and settlement records are deferred and intentionally absent. Field-level definitions for every object are in [platform-design-and-tech-stack.md §2.10](platform-design-and-tech-stack.md#210-field-reference). Domain ownership is:

| Aggregate/context | Owns and is authoritative for | Important boundary |
|---|---|---|
| Identity | Users, credentials, roles, permissions, scoped role assignments, authentication | Other contexts consume identity/authorization contracts, not identity persistence entities. |
| Brand | Brand licensing, licensed properties, brand users/governance, authorization to create collections or issue ADCs; the Brand Application workflow (not built) | A brand-scoped role assignment supplies access scope; do not duplicate brand membership in another table. |
| Catalog | Collections, templates, edition rules, rarity/traits, metadata and media references | Templates are definitions and are not owned by collectors. |
| Collector | Collector profile, account status, KYC/onboarding/eligibility | ADC issuance asks Collector to validate eligibility; Collector does not own ADC state. |
| ADC and ownership | Issued ADC, lifecycle/authenticity state, ownership, provenance, freeze/recovery state, passports and registry entries | The ADC is the asset shown in a collector's Vault; never equate it with a template or token. |
| Custody | Custody accounts, provider references, wallets, wallet status, key-management/recovery workflows, and (later) withdrawal to self-custody | Private keys remain with the custody provider; a collector profile is not a wallet. |
| Blockchain registry | Contract/token references, mint/transfer transactions, token status and reconciliation | Blockchain proof does not store the full collectible or replace off-chain domain records. |
| History and audit | Immutable business history/read models (ADC, transaction, collector, passport timelines); audit actor/action/object/time/source service/correlation and investigation metadata | History is a read model, not the authority for ownership, custody, trading, or chain state. |
| Notification | Delivery of business notifications (email, push, in-app) for issuance, assignment, transfer, recovery, freeze, failed operations, and security-sensitive events | Consumes confirmed domain events; does not decide transaction success. |
| Community (CM-00) | Brand chat rooms, messages, acceptance of the rules, reports, blocks, mutes, bans, moderation log, appeals | The nickname belongs to Collector. Never exposes collector ids, ages or holdings. See [community-chat.md](community-chat.md). |
| Marketplace/trading | Listings, offers, sales, trades and settlement | Deferred from the first MVP. A listing never becomes the ownership source of truth; ownership stays with the ownership ledger, confirmed through custody/blockchain reconciliation. |

## Domain terminology

These terms must be used consistently; the source's rule is that a collector owns **ADCs**, never Collections or Collectible Templates.

| Term | Meaning | Owning context |
|---|---|---|
| Brand | The licensed IP owner that controls product identity, release strategy, and governance. | Brand |
| Collection | A brand-managed release, series, season, drop, set, or campaign. | Catalog |
| Collectible Template | The reusable blueprint of a collectible type that can be issued as many ADCs. | Catalog |
| ADC | One issued Authenticated Digital Collectible: serial number, ownership record, passport, registry entry, custody reference, blockchain proof. | ADC and ownership |
| Collectible | Generic product language only; qualify it as Collection, Template, or ADC in design and code. | context-dependent |

Hierarchy: Brand → Collection → Collectible Template → ADC (example: Pokémon → Pokémon 151 → Charizard Holographic → #0042).

## Brand onboarding and approval

The source separates the **request** from the **issuer**: a `BrandApplication` captures the request, evidence, review status, and decision history; a `Brand` (an approved issuer tenant) exists only after approval. Collector registration is public and self-service; any authenticated user may submit a Brand Application; only a Platform Administrator approves it and creates/activates the Brand.

- Application lifecycle: `DRAFT → SUBMITTED → UNDER_REVIEW → APPROVED → BRAND_CREATED → ACTIVE`; `UNDER_REVIEW → REJECTED`; `ACTIVE → SUSPENDED → REVOKED`.
- Application captures: company and brand name, website, business email, contact person, country, description, licensing/ownership evidence, optional documents.
- Platform Admin responsibilities: approve, reject, request more information, suspend, and revoke (legal, compliance, fraud, governance). Permissions are already specified as `BRAND_APPLICATION:*` and `BRAND:*` in the source.
- Operational gate: only `licenseStatus = ACTIVE` brands may create/publish collections, issue ADCs, register passports, mint, or configure marketplace integrations. The Catalog `BrandCatalogPolicy` port is the existing enforcement point for the Catalog side.
- Status: the Brand module has no application entity or workflow yet; brands are created directly through `POST /api/v1/brands`. See decision D-08 below.

### Decision D-08 (2026-12-30): no Brand Application workflow in the MVP

**Chosen by the loop: the card's recommended option (A). The owner can overrule it.**

| Question | Decision |
|---|---|
| Application workflow (BA-01 to BA-05) | **Deferred.** Platform Admins keep creating brands with `POST /api/v1/brands`, after an agreement made outside the platform. |
| "For brands" on the public site | An information and contact page. How brands get in touch (address or form) is the owner's to name (DOC-05). |
| `licenseStatus` | It is the brand's only lifecycle state: `DRAFT`, `ACTIVE`, `SUSPENDED` or `TERMINATED` (what the source calls revoked). No separate application state exists. |
| Suspend, reinstate, revoke (BA-06) | **Stays in scope**, on its own: it needs a reason and a step-up, and does not depend on applications. |
| Revisit when | Brands come in faster than an admin can handle by hand, compliance asks for the evidence inside the platform, or onboarding opens to brands we did not choose (then with a business verification provider). |

## Blockchain anchoring and Digital Passport model

Source guidance that answers part of decision 4 (what is anchored on-chain):

- The token proves existence, current owner wallet, official-contract origin, and (optionally) anchors off-chain data by hash. It never holds artwork, TCG attributes, collector profile, marketplace state, or the evolving passport.
- Recommended token/registry reference fields: `contractAddress`, `tokenId`, `ownerWalletAddress` (mirrored off-chain), `mintTxHash`, `blockNumber`/`logIndex` (ordering and de-duplication during reconciliation), `issuanceHash` (immutable hash of the issuance package: ADC identity, template reference, serial, context), `initialPassportVersionHash`, `registryCheckpointHash`, `tokenStatus`, `lastReconciledAt`.
- **Recommended default:** keep the original issuance proof immutable. Anchor later passport versions through `RegistryCheckpoint` events or batched root hashes rather than overwriting token metadata or writing every update on-chain. Closed by decision D-04 (2026-12-12), below.
- Digital Passport = mutable current row (version pointer, `authenticityStatus`, operational `status`) over append-only `DigitalPassportVersion` rows (`versionNumber`, `snapshotUri`, `snapshotHash`, `changeReason`, `createdAt`). Previous versions are never overwritten or deleted. `changeReason` values: `INITIAL_ISSUANCE`, `TRANSFER`, `RECOVERY`, `BRAND_CORRECTION`, `DISPLAY_EVENT`, `REGISTRY_UPDATE`.
- Supporting objects the diagram omits: `RegistryCheckpoint` (`rootHash`, `includedVersionCount`, `blockchainTxHash`), `BlockchainEvent` (normalized observed event: `eventType`, `txHash`, `blockNumber`, `logIndex`, `from/toWallet`, `confirmationStatus` observed/confirmed/finalized/reverted), and `VaultItem` (collector read model, never the ownership authority).
- **Built (A-10; the loop chose the details).** `digital_passport` and `digital_passport_version` (`DigitalPassportService`). A version is written once: triggers refuse update, delete and truncate, the passport row cannot change without its next version, and a new version must fit its passport (number, card, state). Who caused a version is not kept in it: for a refund the refund record says so. Version 1 is made in `PackMintService.prepare`, in the transaction that marks the card SUBMITTED, and its hash is what the mint sends; a retry sends the same. A refund that voids a pack revokes the passports (`REVOKED`, `ARCHIVED`). A transfer makes no version, because the passport names no owner. The snapshot (schema 1, canonical JSON, SHA-256) holds the passport and card ids, the salted issuance hash, the hash of the version before, the states, the reason and the time, and never template, serial, salt, metadata file, pack, wallet or person: it also exists while a pack is sealed. It is kept in the database, so it commits with the mint intent; its `snapshotUri` is the name `urn:collectb:passport:{id}:{version}`, and where a published copy lies is recorded apart (R-03). Checkpoints (B-09) need a link table of their own, because a version cannot be updated. No endpoint yet: R-02 has to look at the card and its token too, since version 1 exists before the mint is confirmed. The seeded demo cards have no passport, as they have no registry entry.
- Media checksums prove file integrity only; metadata, passport, and registry hashes belong to those business snapshots, not to `MediaAsset`.

## Lifecycle state reference

The source proposes these state progressions (input to decision 2). Template states match the implemented Catalog lifecycle (plus `CHANGES_REQUESTED`).

| Object | Source-proposed states | Notes / conflicts |
|---|---|---|
| Collectible template | `DRAFT → READY_FOR_REVIEW → APPROVED → PUBLISHED → RETIRED` | Implemented, plus `CHANGES_REQUESTED`. |
| Collection | `DRAFT, REVIEW, PUBLISHED, PAUSED, RETIRED` (field reference) | Implemented as `DRAFT, READY_FOR_REVIEW, CHANGES_REQUESTED, …`; `PAUSED` not implemented. |
| ADC | `CREATED → PENDING_MINT → MINTED → ASSIGNED → FROZEN → RECOVERED / BURNED` | Superseded by the D-02 decision below: three orthogonal fields (`issuance_status`, `mint_status`, `asset_status`) using the `PENDING_ISSUANCE` / `ISSUANCE_FAILED` vocabulary. |
| Blockchain token | `PENDING → MINTED → TRANSFER_PENDING → TRANSFERRED → FROZEN → RECOVERED` | Blockchain context owns it. |
| Ownership record | `ACTIVE → TRANSFER_PENDING → TRANSFERRED → REVOKED / RECOVERED` | Active owner has `validTo = null`; never overwritten on transfer. |
| Custodial wallet | `CREATED → ACTIVE → SUSPENDED → RECOVERY_PENDING → CLOSED` | Custody context owns it. |
| Registry entry | `REGISTERED, DISPUTED, REVOKED, SUPERSEDED` | Only the status changes; hash and salt are written once and the entry goes only with its card (SEC-14). One entry per card, so how an entry is superseded is still to be decided. |
| Digital passport | authenticity `VERIFIED, SUSPICIOUS, DISPUTED, REVOKED, RECOVERED`; status `ACTIVE, LOCKED, ARCHIVED, UNDER_REVIEW` | |
| Marketplace listing (deferred) | `DRAFT → ACTIVE → RESERVED → SOLD / CANCELLED / EXPIRED` | Listings never become the ownership source of truth. |
| Pack definition, purchase order, pack instance, mint batch, payout accrual (epic E13, planned) | See "Pack purchase (epic E13)" under the sequence flows | Designed 2026-12-05; pack definitions built (PK-11, PK-12), the rest not built. |

Source cardinalities worth carrying into schema design: Collection `1→1..*` templates (a collection needs at least one template before issuance, consistent with "collection publication requires a published template"); ADC `1→1` passport, `1→1` registry entry, `1→0..1` token (optional while pending), `1→1..*` ownership records; passport `1→1..*` versions; collector `1→1..*` custodial wallets (see decision 5).

### Decision D-02 (2026-12-04): ADC state machine and naming

**Decided by the owner:** Option B, separate orthogonal state fields, each with its own allowed-transition table, a plain Java enum with one `transition()` guard method per aggregate, and a PostgreSQL CHECK constraint (no state-machine library, no workflow engine). The issuance-flow vocabulary (`PENDING_ISSUANCE`, `ISSUANCE_FAILED`) is used; `CREATED`, `PENDING_MINT`, `MINTED` and `ASSIGNED` are dropped from the ADC lifecycle, and chain progress lives in `mint_status`. This closes decisions 2 and 11 for the ADC; the other objects keep the source-proposed states below until their own decisions (D-03, D-04, D-05) refine them.

Not covered by the owner's answer, recorded as the working default and open to change: the Collection keeps the implemented set (`DRAFT, READY_FOR_REVIEW, CHANGES_REQUESTED, APPROVED, PUBLISHED, RETIRED`, matching the template lifecycle) and `PAUSED` is not in the MVP. Who may cancel an issuance, whether a failed issuance can be retried, and serial reuse were settled in D-01 (below); the edges that follow from it are in the table.

| Object / field | Allowed transition | Triggered by |
|---|---|---|
| ADC `issuance_status` | (new) → `PENDING_ISSUANCE` | Authorized issuer, via the idempotent issuance command (ADC module) |
| | `PENDING_ISSUANCE` → `ISSUED` | System, only when `mint_status` is `CONFIRMED` (verified confirmation, never the request thread) |
| | `PENDING_ISSUANCE` → `ISSUANCE_FAILED` | System or reconciliation job, on a definitive custody or mint failure |
| | `PENDING_ISSUANCE` → `CANCELLED` | Issuer, brand admin or platform operator, only while no token is in flight: `mint_status` is `NOT_SUBMITTED` or `FAILED` (D-01) |
| | `ISSUANCE_FAILED` → `PENDING_ISSUANCE` (retry) | Issuer or platform operator, only if no confirmed token exists (D-01); clears the failure reason |
| | `ISSUANCE_FAILED` → `CANCELLED` | Issuer, brand admin or platform operator; releases the reserved serial (D-01), so an abandoned failure does not leak it |
| | `ISSUED`, `CANCELLED` | Terminal |
| ADC `mint_status` | `NOT_SUBMITTED` → `SUBMITTED` | System (blockchain adapter), after the mint intent is persisted |
| | `SUBMITTED` → `CONFIRMED` | Reconciliation job on verified confirmation (`txHash` + `blockNumber`/`logIndex`) |
| | `SUBMITTED` → `FAILED` | Reconciliation job on a definitive failure or revert |
| | `FAILED` → `SUBMITTED` | System, on an authorized retry |
| ADC `asset_status` | `ACTIVE` → `FROZEN` and back | Platform operator or compliance (custody freeze/recovery hooks) |
| | `ACTIVE` / `FROZEN` → `REVOKED` | Platform administrator |
| | `ACTIVE` / `FROZEN` → `BURNED` | Platform administrator, terminal. Moves only apply once `issuance_status` is `ISSUED` |
| Ownership record | `ACTIVE` → `TRANSFER_PENDING` | ADC module, on a validated transfer command |
| | `TRANSFER_PENDING` → `TRANSFERRED` | System, on confirmation: the record is closed (`validTo` set) and a new `ACTIVE` record is created, never overwritten |
| | `TRANSFER_PENDING` → `ACTIVE` | System, when the transfer fails or is cancelled |
| | `ACTIVE` → `REVOKED` / `RECOVERED` | Platform administrator or the recovery workflow |
| Blockchain token | `PENDING` → `MINTED` | Blockchain context, on confirmation |
| | `MINTED` → `TRANSFER_PENDING` → `TRANSFERRED` | Blockchain context, following the transfer submission and its confirmation |
| | `MINTED` → `FROZEN` → `RECOVERED` | Blockchain context, on a custody freeze and recovery |
| Custodial wallet | `CREATED` → `ACTIVE` → `SUSPENDED` → `RECOVERY_PENDING` → `CLOSED` | Custody context (provider callbacks, platform operator for suspend and recovery) |
| Registry entry | `REGISTERED` → `DISPUTED` / `REVOKED` / `SUPERSEDED` | Registry context: dispute and revoke by platform operator or compliance, superseded by a newer entry |
| Digital passport | authenticity `VERIFIED` → `SUSPICIOUS` → `DISPUTED` → `REVOKED` / `RECOVERED`; status `ACTIVE` ↔ `LOCKED` / `UNDER_REVIEW`, `ARCHIVED` | ADC module, on compliance or operator action, and a refund revokes at once; each change writes a new immutable passport version |

Guard rules implemented in A-03 (`Adc.transitionIssuance`, `transitionMint`, `transitionAsset`; each rejects with `AdcTransitionException` and leaves the ADC unchanged): `ISSUED` needs `mint_status` `CONFIRMED` and stamps `issued_at`; `ISSUANCE_FAILED` needs a reason and `mint_status` `NOT_SUBMITTED` or `FAILED`; mint moves only while the issuance is `PENDING_ISSUANCE`; asset moves only once it is `ISSUED`.

Implementation notes (for A-02, A-03): each field is a VARCHAR with a CHECK constraint (no native Postgres enums), the guard method rejects any transition not listed above, and A-03 carries a unit test for every allowed and forbidden transition. Mint progress is never inferred from `asset_status`.

### Decision D-01 (2026-12-04): edition reservation and serial allocation

**Decided by the owner ("recommended" on the D-01 board task):**

| Question | Decision |
|---|---|
| Allocation | **Limited editions:** a pre-allocated serial pool. When a template is approved, one `edition_serial` row per edition is inserted as `FREE`; issuance claims one with `SELECT ... FOR UPDATE SKIP LOCKED LIMIT 1` (`RESERVED`; packs take the lowest free one, direct issuance the highest, A-12), and finalisation marks it `CONFIRMED`. **Open or unlimited editions:** an atomic per-template counter (`UPDATE ... SET next = next + 1 ... RETURNING`); these may leave gaps and never reuse a number. |
| Reserve point | At `PENDING_ISSUANCE`, in the same transaction that creates the ADC. A serial is never assigned from the request thread's memory or after the fact. |
| Gap and reuse | A `CANCELLED` issuance releases its serial back to `FREE`, so limited editions stay gapless and the serial is reused. A `CONFIRMED` serial is never released or reused. An `ISSUANCE_FAILED` issuance keeps its reservation so a retry gets the same serial; it is released only when the issuance is cancelled. |
| Who may cancel | The issuer, a brand admin, or a platform operator, only while no token is in flight (`mint_status` `NOT_SUBMITTED` or `FAILED`), from `PENDING_ISSUANCE` or `ISSUANCE_FAILED` (per D-02). Never the collector. Permission keys and roles: D-06. |
| Retry | An `ISSUANCE_FAILED` issuance may be retried by an issuer or operator, only if no confirmed token exists for it; the retry keeps the idempotency key and serial. |
| Edition size after approval | Immutable for everyone. A different size needs a new template. Before approval (`DRAFT`) it stays editable. |

Backstops and proof: `unique(template_id, serial)` and the issuance idempotency key (A-05); A-04 proves exactly-once allocation with a Testcontainers concurrency IT. Capacity is exact: the pool size equals the edition size. Left to implementation (A-02): the edition-size threshold above which a limited edition uses the counter instead of the pool, so approval does not insert millions of rows.

### Decision D-06 (2026-12-18): who may issue ADCs

**Decided by the owner in chat.** This covers direct issuance by a brand (A-07, A-13); ADCs from a pack sale are created by the system after confirmed payment and are not affected.

| Question | Decision |
|---|---|
| Who issues | A new brand-scoped role `BRAND_ISSUER`, granted per brand with the existing scoped role assignments. It is a privileged role. Brand Admins grant and revoke it. |
| Permission keys | `ADC:ISSUE`, `ADC:READ`, `ADC:CANCEL`. Keys are `RESOURCE:ACTION` in upper case, like the existing ones; `adc:*` in older text means these. |
| Role grants | `BRAND_ISSUER`: `ADC:ISSUE`, `ADC:READ`, `ADC:CANCEL`. `BRAND_ADMIN`: `ADC:READ`, `ADC:CANCEL`, not `ADC:ISSUE`. `PLATFORM_ADMIN`, `BRAND_EDITOR` and `BRAND_VIEWER`: none of the three. |
| Step-up | Issue, cancel and retry need a fresh second factor (D-09). |
| Second approver | None for now. A rule by batch size or per brand may be added later. |
| Platform operator | Not added yet, so only the brand cancels or retries. This narrows the "platform operator" in D-01 until such a role exists. |

Every check is the permission plus the brand scope of the template being issued. Nobody may grant `BRAND_ISSUER` to themselves (owner, 2026-12-18): the grant is refused when the grantee is the acting user, on every assignment path, so a Brand Admin who should also issue needs another Brand Admin or a platform admin to grant it. A-07 enforces this. Built in A-07: the seed (`008-adc.xml`), the self-grant refusal, and the `IssuanceAuthorityPolicy` port in `collectb-adc` with its Platform API adapter, which the issuance flow (A-12) calls inside its transaction. Cancel is allowed for a brand that is no longer ACTIVE, so a stuck issuance can release its serial; issue and retry are not. `BRAND_ISSUER` carries no catalog read permission: someone who must browse templates is also given `BRAND_VIEWER`. Accepted for now, from the A-07 security review: the rule stops one account, not one person (a Brand Admin can grant the role to a second account they control; `assigned_by` records it), and a revoked grant stays usable until the current token expires.

#### ADC schema (A-02, changelog `008-adc.xml`)

Decisions taken with the recommended option under the owner's standing permission (2026-12-04):

- **Shape.** `adc` (template, brand, initial collector, `serial`, the three D-02 status columns with CHECKs, optimistic-lock `version`, `failure_reason`, `issued_at`, timestamps; `unique(template_id, serial)`), `edition_serial` (pool: `FREE`/`RESERVED`/`CONFIRMED`, primary key `(template_id, serial)`, partial index on FREE rows for the `SKIP LOCKED` claim) and `edition_counter` (`next_serial`, nullable `max_serial` for open editions, `taken_from_top` for direct issuance, A-12). The idempotency key lives in the A-05 issuance-request table, not on `adc`.
- **Cross-module references are real foreign keys** on UUID columns with `ON DELETE RESTRICT` (one shared schema, as `collection.brand_id` and `collector.user_id` already do); Java entities hold plain UUID fields and never join across modules. `adc.brand_id` is denormalised from the template's collection so brand-scoped queries need no join into Catalog; `initial_collector_id` is the recipient at issuance, not the owner (ownership records, A-09).
- **Cross-field CHECKs back the entity guard (A-03):** `ISSUED` needs `mint_status = CONFIRMED` and `issued_at`; asset status moves only once `ISSUED`; a `CANCELLED` or `ISSUANCE_FAILED` ADC has no token in flight (`mint_status` `NOT_SUBMITTED` or `FAILED`).
- **Pool threshold:** limited editions up to 100000 use the pool; larger ones use the counter with `max_serial` as the cap and may have gaps (default, configurable as `collectb.adc.edition.pool-max-size`, wired in A-04).
- **Pool provisioning:** Catalog will expose a port called inside the template-approval transaction and the ADC context implements it through an adapter in platform-api (A-04), so approval and pool creation succeed or fail together and Catalog never knows ADC.
- **Uniqueness backstop:** `uq_adc_template_serial` is a partial unique index that excludes `CANCELLED` ADCs, because a cancelled ADC returns its serial to the pool and the same serial is issued again.
- **Allocation service (A-04):** `EditionAllocationService` provides `provisionEdition` (idempotent, pool or counter by size), `tryClaim` and, from the top, `claimHighest` (pool row via `FOR UPDATE SKIP LOCKED`, or atomic counter `UPDATE ... RETURNING`), `attach`, `confirm` and `release`. The claim, ADC insert and attach run in one local transaction with no external call; a claimer may briefly see sold-out while the last free serials are held by in-flight transactions, and a retry succeeds. Catalog's `TemplateApprovalHook` port is called inside the approval transaction and `TemplateApprovalEditionAdapter` (platform-api) provisions the serials. Templates seeded as already published (dev seed) have no pool until provisioned.
- **Issuance requests (A-05):** `issuance_request` is unique on `(brand_id, requested_by_user_id, idempotency_key)` and stores a SHA-256 fingerprint of template and collector. `IssuanceRequestService.register` inserts with `ON CONFLICT DO NOTHING` then reads, so concurrent retries create one row; the same key with a different payload raises `IdempotencyKeyConflictException`. Its `status` (`RECEIVED`, `ACCEPTED` with an `adc_id`, `REJECTED` with a reason) records how the request was handled; issuance progress stays on the ADC.
- **Open editions:** `collectible_template.edition_size` stays a positive integer for now; supporting a truly unlimited template is a Catalog change deferred until it is needed. The counter table already allows it.

### Decision D-03 (2026-12-12): custody and blockchain providers

**Decided by the owner in chat (recommended option A).**

| Question | Decision |
|---|---|
| Providers in the MVP | **Sandbox adapters only**: in-process deterministic fakes behind `CustodyPort` (K-03) and `BlockchainPort` (B-03) that can delay, fail, replay and reorder. No vendor accounts, keys or cost. They must be disabled in production. |
| Finality rule | A transaction is final when the adapter reports at least **N confirmations**. N is a configuration property, never a constant in code; the sandbox default is 3 (simulated). With a real provider its completion event is also required. Submission accepted is never final. |
| Test network | None for the MVP. **Polygon Amoy** with a real chain adapter (B-08) comes before any public launch. |
| Real custody provider | Chosen after a custody and regulatory review. |

### Decision D-04 (2026-12-12): what is anchored on-chain

*Contract interface and anchor spec (B-06): [blockchain-contract-spec.md](blockchain-contract-spec.md), its six decisions accepted by the owner on 2026-12-20.*

**Decided by the owner in chat (recommended option B).**

| Question | Decision |
|---|---|
| At mint | `issuanceHash` and `initialPassportVersionHash`, immutable. |
| Later passport versions | Anchored by periodic **Merkle checkpoints**: a registry contract records the root of all passport-version hashes created since the last checkpoint (B-09); inclusion is proven with a Merkle proof. A version is unproven until its checkpoint confirms. |
| Hash format | Snapshot hashes are **SHA-256 over RFC 8785 (JCS) canonical JSON**; the Merkle tree uses **keccak256** so the contract can verify proofs. Each snapshot records its algorithm and canonicalization version. |
| Cadence | Configurable by time or number of versions; default daily. |
| Never on-chain | Personal data. |
| Public content-addressed storage | Not in the MVP (D-10); looked at again once public passport snapshots exist. |

For sealed packs the per-ADC salt of PK-04 applies to `issuanceHash`, and the initial passport covers the card only through that hash, so it cannot reveal the template either (A-10).

### Decision D-05 (2026-12-12): custodial wallets and transfers

**Decided by the owner in chat (recommended option A).**

| Question | Decision |
|---|---|
| Wallets per collector | **One platform-managed wallet** in the MVP; the schema is shaped for 1:N so more can be added without redesign. |
| When it is created | Inside the first issuance, idempotent by collector id (K-04). If creation fails the issuance stays `PENDING_ISSUANCE` and is retried. |
| Transfers | **Platform custodial wallets only.** No withdrawal to external addresses until a legal review. |
| Wallet states | `CREATED`, `ACTIVE`, `SUSPENDED`, `RECOVERY_PENDING`, `CLOSED`. |
| Keys | No key material in platform tables. |
| Sealed-pack transfer | The exception settled on 2026-12-06 stands: the ownership ledger moves first and the chain transfer follows. |
| Single-card transfer (owner, 2026-12-27) | The same: ledger first, chain follows. A card moves again only after its last transfer, and its pack's, is confirmed. |

**No self-custody for now (D-14, owner decision 2026-12-26; its other questions stay open).** The release role is not granted at deployment, so no card can leave custody; enabling it later means granting the role and building the off-chain part. The platform keeps the power to move or burn a released card (owner decision, same day): exceptions only, two approvals, enforced off chain. No royalties in the contract. The B-06 interface can release one revealed card at a time to the collector's wallet; there is no switch for all cards. Nothing calls it, so D-05 (platform custodial wallets only) is unchanged. Offering withdrawal later needs the remaining D-14 answers and off-chain ownership that follows the chain for released cards (spec §11).

**Custody module (K-01, built).** `collectb-custody` is plain Java with no sibling or provider dependency. `CustodyPort` offers `resolveOrCreateWallet(collectorId, idempotencyKey)`, `findWallet`, `findWalletOfCollector` and the freeze, recovery and close hooks `suspend`, `reinstate`, `beginRecovery`, `completeRecovery`, `closeWallet`; every changing call takes an idempotency key. It speaks only platform types (`CustodyWallet` is wallet id, collector id and status; no provider id, address or key material), and `CustodyPortContractTest` fails if any type reachable from the port is neither platform-owned nor plain Java (key, network and I/O types count as provider types). A new wallet may still be `CREATED` until the provider confirms; callers use only `ACTIVE` wallets and leave dependent work pending. Failures are `CustodyException` (definitive), `CustodyUnavailableException` (retry), `WalletNotFoundException` and `IllegalWalletTransitionException`. The loop chose the transition table, which extends the chain of the lifecycle table: CREATED to ACTIVE, SUSPENDED (a freeze that arrives before the provider confirms) or CLOSED; ACTIVE to SUSPENDED or CLOSED; SUSPENDED to ACTIVE, RECOVERY_PENDING or CLOSED; RECOVERY_PENDING to ACTIVE, SUSPENDED (recovery failed) or CLOSED; CLOSED final. A repeated `resolveOrCreateWallet` reconciles with the provider and returns the current status, which is how a wallet becomes ACTIVE (no separate confirm call); a different key for a collector with a usable wallet returns that wallet; the same key for another collector is refused; a collector with only CLOSED wallets gets a new one; the caller never holds a database transaction open across the call. Left out on purpose and open for K-02 and K-05: an actor parameter for audit events and a non-secret wallet address for the blockchain port. Tables, the sandbox adapter and the service come with K-02 to K-04.

**Custody schema (K-02, built).** `015-custody.xml` adds `custody_account` (one per collector, unique `collector_id`, provider and provider account reference) and `custodial_wallet` (provider wallet reference, public wallet address, status with a check constraint equal to `WalletStatus`, version). The loop chose: at most one wallet per account that is not CLOSED (partial unique index); a wallet beyond CREATED must have its provider reference and address; address and provider reference are unique; the address column accepts only the 20-byte public form. No key material column exists and `CustodySchemaIT` fails if a column name suggests one. The idempotency-key record for `resolveOrCreateWallet` is left to K-04.

**Sandbox custody provider (K-03, built).** `CustodyProvider` (create wallet, find wallet, change status; all keyed by request key) is the custody context's own seam to a provider; the service of K-04 will persist its intent, call it, and record the answer. `SandboxCustodyProvider` is the D-03 fake: deterministic references and addresses from a hash of the request key, a CREATED to ACTIVE delay, latency, injected transient failures and definitive refusals through `SandboxScenario` (`collectb.custody.sandbox.*`). It exists only with `collectb.custody.provider=sandbox`, and `SandboxCustodyProviderGuard` refuses startup unless the profile is development or test (never with prod or production). Chosen by the loop: the provider seam sits inside the custody module, not behind `CustodyPort`, so `CustodyPort` stays free of provider types.

**Wallet service (K-04, built).** `CustodyService` implements `CustodyPort` over the custody tables with plain JDBC. Order of every call: short transaction (lock the collector's custody account or the wallet, store the intent: wallet in CREATED or a `custody_request` row), provider call with no transaction open, short transaction recording the answer. One custody account per collector, locked first everywhere (the lock order is account, then wallet), so concurrent first calls give one wallet. `custody_request` (changeset 015-02) holds one row per idempotency key with outcome PENDING, DONE or REFUSED; a PENDING row is finished by the same key, a REFUSED one is replayed as a refusal. Chosen by the loop: each operation has its own start states (suspend from CREATED, ACTIVE or RECOVERY_PENDING; reinstate and begin recovery from SUSPENDED; complete recovery from RECOVERY_PENDING; close from any non-final status); `findWalletOfCollector` returns the open wallet, else the latest closed one; a repeated resolve talks to the provider only while the wallet is still CREATED. The port bean exists only with the sandbox provider; no authorization lives here, callers (issuance, admin endpoints) decide who may ask.

**Blockchain port (B-01, built).** `collectb-blockchain` is plain Java with no sibling or chain-library dependency. `BlockchainPort` offers `submitMint(adcId, wallet, issuanceHash, passportHash, idempotencyKey)`, `submitMintBatch` (one pack, at most 500 items, retried as a whole), `findMint(adcId)` (the card's "getStatus"), `findMintBatch(key)` and `observedEvents(cursor, limit)`. It speaks only platform types: `WalletAddress` and `TransactionHash` (public), `ProofHash` (32-byte hex, D-04), `TokenRef` (chain, contract, token id), and views with the state, confirmations and the configured N. The loop chose these rules, after a review that found gaps: one key namespace for single and batch submits; the same key with other content is an `IdempotencyConflictException`; at most one live mint per ADC (a submit under another key returns it, and after FAILED a new key starts a new attempt, which is how the ADC's FAILED-to-SUBMITTED retry maps); a well-formed request that the chain side then fails is a FAILED view with a `MintFailure` code, a call that cannot be accepted throws (`BlockchainUnavailableException` is retryable with the same key); the caller treats a mint as minted only when CONFIRMED (at least N confirmations, D-03) and may call a pack failed only when its batch is `settled()` and not `allConfirmed()`; the caller orders operations (transfer only after CONFIRMED) and the chain side signs with the platform operator account, so no custody call or key crosses the port. Observed events are identified by transaction hash and log index, delivered in delivery order (not chain order, repeats and REVERTED redeliveries allowed), and carry token, confirmations and state; a REVERTED report after CONFIRMED is a mismatch that reconciliation flags (B-05), never a silent step back. Mint lifecycle: SUBMITTED to CONFIRMING, CONFIRMED or FAILED; CONFIRMING to CONFIRMED, REVERTED or FAILED; REVERTED to SUBMITTED or FAILED. Transfers were added by PK-34b (`submitTransfer`, `findTransfer`); burns by PK-34c (`submitBurn`, `findBurn`); the sealed-pack reveal and checkpoints (B-09) are addable later. `BlockchainPortContractTest` (with a shared `PortLeakDetector`) fails if a provider, key, network or I/O type becomes reachable from the port. Tables, the sandbox adapter and reconciliation come with B-02 to B-05.

**Blockchain schema (B-02, built).** `016-blockchain.xml` (appended, no local database reset needed) adds `blockchain_mint_request` (one row per idempotency key: the single key namespace of the port, its kind SINGLE/BATCH, item count and a content fingerprint, so "same key, other content" is a comparison), `blockchain_token` (one row per mint attempt of an ADC: `attempt_no`, mint state as `MintState`, token status PENDING to MINTED and onwards, the recipient at mint kept apart from the owner mirror, chain references that are all-or-nothing, confirmations with the required N, failure code, mismatch flag and `last_reconciled_at`), `blockchain_event` (unique on `(tx_hash, log_index)`, so a redelivery is an upsert; a disposition NEW/MATCHED/IGNORED/MISMATCH makes reconciliation a queue that drains) and `blockchain_cursor` (where an event consumer stopped). Rules enforced in the schema: at most one live (not FAILED) attempt per ADC, a chain token and a mint transaction/log belong to one token, a confirmed mint has at least N confirmations and a seen transaction, a CONFIRMING one has some but fewer, and a failure code goes with FAILED only. The service must keep the rest: batch size and contiguous positions, never lowering confirmations or moving CONFIRMED back on a redelivery, a REVERTED report after CONFIRMED setting the mismatch flag (the loop chose this, matching the port), clearing the chain references together on REVERTED to SUBMITTED, and setting `updated_at` and `version`. `adc.mint_status` stays the ADC context's own mirror; the blockchain module never writes `adc`. No key material, personal data or per-ADC salt is stored; `BlockchainSchemaIT` checks column names.

**Sandbox chain (B-03, built).** `ChainProvider` (submit mints as one transaction, find a mint by request key and ADC, read events after a cursor) is the blockchain context's own seam to a chain; the service of B-04 will persist its intent, call it and record the answer. `SandboxChainProvider` is the in-process fake of decision D-03: numbered blocks, a submission is included in the next block, a mint is CONFIRMING from one confirmation and CONFIRMED at N (default 3, `collectb.blockchain.confirmations`, snapshotted per submission). With a block time of zero it moves only on `mine()`, so tests are fully deterministic; with a block time (2 s in the development profile) it follows the clock. The `SandboxChainScenario` can add latency, make the next calls unavailable, make the next calls unavailable after the chain accepted them (the crash-after-submit case), refuse submissions (REJECTED), make transactions fail on-chain (CONTRACT_ERROR), stall transactions until `expireStalled()` (EXPIRED), reorganise the last blocks (`reorg(depth)`: dropped transactions are reported REVERTED and come back under a new hash with the same token number), redeliver events and reverse a page. The loop chose these rules, after a review: `MintState` allows REVERTED to SUBMITTED, CONFIRMING or CONFIRMED (the chain includes the transaction again); a mint that reached CONFIRMED stays CONFIRMED in `findMint` even if a deeper reorganisation drops its transaction, and only the event stream reports the revert (the mismatch of B-05); a transaction that failed on-chain is final and never reorganised; a reorg keeps the height. Cursors are `sbx:<run>:<position>`: a cursor of an earlier run restarts the stream (a safe replay), and the development configuration starts token numbers at the start time in milliseconds so a restart cannot reuse a number that the database already holds. `SandboxChainProviderGuard` refuses `collectb.blockchain.provider=sandbox` unless the profile is development or test, and always under prod/production; there is no `BlockchainPort` bean yet (B-04). Known: one-at-a-time throughput and a catch-up loop per missed block (a test double), no stale-event delivery mode, a deploy with no profile falls back to the default development profile and passes the guard (as for the custody sandbox and the dev seed).

**Mint service (B-04, built).** `BlockchainService` implements `BlockchainPort` on plain JDBC over the B-02 tables and the `ChainProvider` seam, in the order of the custody service: a short transaction registers the key (with a content fingerprint) and stores one SUBMITTED `blockchain_token` row per item before anything is sent; the chain is called with no transaction open; a second short transaction records the answer. The service refuses to run inside a caller's transaction. `findMint` and `findMintBatch` refresh a mint that is not final from the chain and fall back to the stored record when the chain cannot be reached; `observedEvents` passes the chain's feed through (persisting and reconciling events is B-05). The loop chose these rules, after a review: the key is looked up first (same key and content returns that request's own result, other content or kind is an `IdempotencyConflictException`), only then the one-live-mint-per-ADC rule (a single submit returns the live mint, a batch with such an ADC is refused with `MintInFlightException` naming the ADCs); a definitive refusal by the chain is stored as FAILED (REJECTED) so no row stays pending for ever and the ADC is free, while an unexpected provider error or a lost answer is "unavailable" and leaves the intent pending; an answer is applied only if it is for the same ADC and a move `MintState.canMoveTo` allows (a forbidden move sets `mismatch_code=ILLEGAL_MOVE` and changes nothing, an older answer with fewer confirmations is ignored, a final row never changes); provider messages never cross the port; unique-index races retry three times. For B-05: a row still SUBMITTED is either "intent stored, call lost" or "chain accepted, nothing seen yet"; the chain's `findMint` empty means the first, and the stored key, wallet and hashes let reconciliation resubmit with the same key, which is idempotent. The port Javadoc now states the trust note: callers authorise the ADC, the wallet and the hashes, derive keys on the server, and never call inside a transaction; a single submit that returns an existing live mint does not check that its wallet and hashes match (the view carries neither), which a later port change may add. The bean exists only with the sandbox chain.

**Reconciliation (B-05, built).** `BlockchainReconciler` runs on a timer in the sandbox setup (`BlockchainReconciliationJob`, every 30 s, `collectb.blockchain.reconciliation.*`; off with `enabled=false`) and does two things. *Open mints*: every record that is not final is asked about at the chain and moved only along `MintState.canMoveTo`; a SUBMITTED record the chain does not know after `resubmit-after` (2 min) is submitted again under its own key with its stored wallet and hashes (idempotent); a record the chain no longer knows after it had seen it is flagged `CHAIN_FORGOT_MINT`; `last_reconciled_at` is set on every look. *Events*: the feed is read from the stored cursor `platform`, every event is stored once by (transaction hash, log index) so a redelivered, repeated or reordered event only updates its row (confirmations never go down, CONFIRMED never goes back), the cursor moves in the same transaction as the page, and each event is matched to a record by its token. The loop chose these rules, after a review: what does not fit is flagged on the record (`mismatch_code`, first flag kept, never cleared) and the event (MISMATCH), and nothing is changed: `CONFIRMED_MINT_REVERTED`, `MINT_WALLET_DIFFERS`, `MINT_DUPLICATE` (a confirmed token minted again in another transaction), `MINT_POSITION_DIFFERS` (compared only when both sides are final, because a reorg may move the same transaction to another block), `UNEXPECTED_TRANSFER`, `UNEXPECTED_BURN`, `TOKEN_REFS_CHANGED` and `CHAIN_FORGOT_MINT`; a chain answer that is behind the record is a stale read and is ignored, not flagged; events for tokens the platform did not mint end IGNORED after `unmatched-grace` (10 min), and an event that came before its record knew the token is matched later, never swept; an event the tables cannot hold is skipped and counted so one bad event cannot stop the feed. Known: a stale REVERTED delivery followed by a recovery under the same hash can flag a confirmed mint, which is a prompt for a person, not a fix; an operator tool to clear a flag after review, metrics and alerts beyond a warn log line, and persisting events on the port's own `observedEvents` are not built; the resubmit repeats every wait period while the chain still does not know the mint.

**Pack mint (PK-34, built, first slice).** A filled pack is minted as one batch and its cards become ISSUED, so a bought pack can be opened (in the sandbox setup; `collectb.pack-mint.enabled`, on in the development profile, off in the ITs that fill packs). `PackMintRequestedConsumer` (outbox consumer `pack-mint`) only stores a `pack_mint` attempt for a sealed pack (no custody or chain call, so an outage cannot lose the event); `PackMintOrchestrator`, run every 5 s with no transaction open, moves each open attempt one step: PENDING (the buyer's custody wallet must be ACTIVE and have an address, `CustodyPort.findActiveWalletAddress`; then `PackMintService.prepare` stores a per-card random 32-byte salt in `registry_entry.proof_salt`, the issuance hash and marks the cards SUBMITTED), SUBMITTING (send `BlockchainPort.submitMintBatch`, the cards ordered by their random ids and never by the draw, under the key `pack-mint:{pack}` or `pack-mint:{pack}:{attempt}`, safe to repeat), SUBMITTED (read `findMintBatch` and settle each card: CONFIRMED gives mint CONFIRMED and ISSUED; FAILED, only when the batch is settled, gives mint FAILED). The loop chose these rules, after a review: tokens go to the wallet of the collector the cards were issued to, even if the sealed pack moved meanwhile (a transfer of a sealed pack goes to the chain after the mint confirms, a later card); a failed attempt is followed by an attempt for the failed cards only, under a new key, at most 3 attempts, so no card gets two live tokens (the port refuses a second live mint); the cards are SUBMITTED before the chain is called, so `PackVoidService` refuses a pack in flight; a definitive refusal fails the cards only if the chain has no batch under the key, a key conflict or a mint in flight is never turned into FAILED; a late answer for an attempt that is no longer open, or for a card of a later attempt, changes nothing; attempts that cannot move are touched so they cannot starve the rest; a PENDING attempt of a pack that is no longer sealed is cancelled without a wallet. Hashes (D-04): issuance = SHA-256 of canonical JSON (sorted keys) of adc, brand, template, serial, salt and version 1; passport hash = the hash of the first passport version (A-10); the salt and template never leave the registry and are in no event, log or API (the events still name pack and order only). Tables: `pack_mint`, `pack_mint_item`, nullable `registry_entry.proof_salt` (017 changeset, appended; back the registry table up with the salt, without it the hash cannot be verified). Not built, follow-up cards: the sealed-pack reveal (B-06), a `STUCK` state with an alert and an operator or refund path for an attempt that can never be submitted (wallet suspended or closed) or ends FAILED after 3 attempts (the cards stay SUBMITTED or FAILED and the pack is neither openable nor refundable until then), and the collector eligibility check before creating the wallet (built since, PK-34e). Obligations from PK-35 are met for minting (lock pack then cards in id order, recheck sealed, ignore a voided pack); the burn is met by PK-34c.

**Stuck pack mints (PK-34d, built).** `pack_mint.stuck_at` and `stuck_reason` flag an attempt for an operator: `NO_PROGRESS` when an open attempt of a sealed pack has not moved for `collectb.pack-mint.stuck-after` (default 1 hour), `ATTEMPTS_EXHAUSTED` when the last attempt failed and no automatic retry follows. The flag does not change the status, so a slow attempt is still polled and moving clears it. The alert is one ERROR log line, `pack_mint_stuck pack_id=...` (there is no metrics stack yet; production needs a rule on it). A platform administrator with `PACK_MINT:OPERATE` and the refund MFA step-up can `POST /api/v1/admin/packs/{id}/mint/retry` or `/release` with `{attempt, reason}`; both are recorded in the write-once `pack_mint_operator_action` (the audit record until the Audit module), a release as `RELEASE_REQUESTED` before anything is fenced, so it has its operator however it is finished. Retrying an open attempt keeps its key, because what happened under it may be unknown; a failed or released attempt is followed by a new attempt under a new key. **Invariant: a card becomes FAILED without a chain answer, and so refundable, only after `BlockchainPort.fenceMintKey(key, cards)` returned true.** The fence is a `FENCED` row on the request-key primary key and is refused if the key was ever registered or if any of the cards has a mint that is not FAILED under any key; an empty `findMintBatch` is not proof, since a call that timed out can still arrive. A real chain adapter must keep "nothing reaches the provider before the request row is committed". A fence the mint job placed itself after a definitive refusal ends as a FAILED attempt and is retried; an operator's ends as RELEASED. Also fixes PK-34: a `MintInFlightException` was treated as a definitive refusal. Changeset 018 is appended. Open: no admin screen or list of stuck packs; a definitive refusal of a re-send of an already registered key is still stored as FAILED (B-04 behavior), which must be checked against the real provider before the Amoy adapter.

**Refused re-sends (B-04b, built).** `blockchain_mint_request.send_count` (changeset 019, appended) counts the sends of a key, claimed under the request row lock before every `ChainProvider.submitMints` call (service and reconciler). A thrown refusal is recorded FAILED only when it answers the only send of the key and every row is still SUBMITTED; a refused re-send leaves the rows open and logs `mint_resend_refused`, because the earlier send may have been minted. This fails closed: a mint whose re-sends are refused for good stays stuck until a person resolves it (no operator action for that yet, card B-04c). A real adapter must also: throw a definitive refusal only when nothing was broadcast, never retry a send internally, and return a FAILED view only if it is durable for the key.

**Mint eligibility (PK-34e, built).** The pack mint asks `CollectorEligibilityPolicy` about the collector the cards were issued to before it asks custody for a wallet, and reconciliation asks `MintResendPolicy` (implemented in platform-api with the same check) before it re-sends a stored batch. A suspended, closed or ineligible buyer therefore gets no wallet and no new send, and a reinstated one is minted as usual. While it waits, the pack stays sealed and is flagged stuck after `stuck-after`: an attempt that is still PENDING can be refunded at once, a SUBMITTING one with nothing stored at the chain module can be released and then refunded, and one whose batch is already stored waits, because an earlier send may have landed (see B-04c). The check is point in time.

**No transfer before the mint (PK-34f, built; owner decision 2026-12-17).** A sealed pack can be transferred only once every card in it is `ISSUED`; until then the transfer endpoint answers 409, checked under the pack row lock and before the recipient is looked at. Buyer and holder are therefore the same collector until the tokens exist, so a stuck mint, a suspended buyer or a refund for a failed mint never involves a recipient.

**Token burn of a refund (PK-34c, built).** The refund does not wait for the chain. `PackBurnOrchestrator` (every 5 s, `collectb.pack-burn.enabled`, on in the development profile and required wherever refunds happen) takes each `pack_void` whose `chain_status` is open and burns all the pack's confirmed tokens in one transaction, under the key `pack-burn:{packId}:{attempt}` (changeset 021: `blockchain_burn`, token statuses `BURN_PENDING` and `BURNED`). An unknown outcome is retried under the same key; FAILED releases the tokens and is retried later under a new key, without end; a burn not confirmed within `stuck-after` (1 h) logs `pack_burn_stuck` once. A token flagged by reconciliation is burned all the same: its card is already void. Reconciliation matches BURN events by token and transaction, and still flags a burn the platform did not ask for. There is no operator retry action or screen. Where the job is off, nothing is burned and nothing alerts, so a deployment that can refund must turn it on. Amoy adapter obligations (B-06, B-08): burn all tokens of a request in one transaction, report FAILED only when nothing was burned, give the signer a burn role, and skip a token that is already burned (decided 2026-12-20, B-06), so it does not block the rest of its pack; echo the burned tokens so the answer can be checked against the request.

**Sending one card (TR-02 to TR-07, built).** A gift row (`card_gift`) and an active `card_reservation` hold the card while the offer is open; a partial unique index allows one per card, and `OwnershipLedgerService` refuses to move or close a reserved card for anything else. Accepting moves the ledger, uses the reservation up and writes `card_transfer` in one transaction. `CardTransferOrchestrator` (every 5 s, `collectb.card-transfer.enabled`, on in the development profile; without it the endpoints are absent, while `CardGiftExpiryJob` still ends old offers) makes the chain follow, with keys `card-transfer:{id}:{attempt}` and one `card_transfer_stuck` alert after `collectb.card-transfer.stuck-after` (1 hour). Lock order: the gift, the sale of the card's pack, the pack, the card, its reservation, its open ownership row. The recipient is named only by their collector code (`collector_code`, Collector context).

**Bids and sales between collectors (TR-09 to TR-13, built, test payments only).** `collectb-market` holds bids and answers and knows neither money nor ownership; `collectb-commerce` holds the sale with its payment (`trade_order`) and the seller's payouts; the `market` package of platform-api puts them together with the card reservation and the ledger. `collectb.market.enabled` is on in the development profile only, and `MockPaymentProviderGuard` stops a start with it anywhere else; without it the endpoints are absent. The provider is called outside a transaction, after the intent is saved, and `TradeRecoveryJob` finishes what a crash or a lost message left. Ownership, the reservation, the bid and the sale change in one transaction, and the single-card transfer job then makes the chain follow. Lock order: the sale, the bid, the sale of the card's pack, the pack, the card, its reservation, its open ownership row. Details and the open legal questions: [collector-trading.md](collector-trading.md) and PK-06.

**Pack transfers on chain (PK-34b, built).** The ledger moves when the collector gives the pack; `PackTransferOrchestrator` (every 5 s, `collectb.pack-transfer.enabled`, on in the development profile) makes the chain follow. One `pack_transfer` row is one chain transaction moving all the pack's tokens. Only the head of a pack is worked on, the lowest `sequence_no` that is not CONFIRMED, so a later transfer waits for an earlier one. The key is `pack-transfer:{transfer}:{attempt}`: a timeout or unknown outcome is retried under the same key, and the attempt goes up only after the previous one is recorded FAILED. A failed transfer is retried without end (backoff 1 minute to 1 hour) and never skipped; a head that has not confirmed within `stuck-after` (1 hour) logs `pack_transfer_stuck` once. The orchestrator is the only sender, so the recipient's eligibility is checked in one place; reconciliation never sends transfers. In the blockchain context (`blockchain_transfer`, `_item`, `_hash`, changeset 020) the tokens are TRANSFER_PENDING while a request is live and get the new owner only on CONFIRMED. A transfer event is the platform's when a request for that move of that token was seen in the event's transaction, including one a reorg replaced; an event in an unknown transaction on the same route waits while such a request is open and is flagged `UNEXPECTED_TRANSFER` otherwise. A flagged token is not sent, neither first nor again.

A pack can be passed on only once its previous transfer is CONFIRMED on the chain (PK-34g, owner decision 2026-12-17; the endpoint answers 409), so a suspended or closed holder can never leave later holders waiting behind a transfer that is not sent, and the chain order cannot differ from the ledger order. The head-of-pack rule in the orchestrator stays as a second guard. Known and open: a send that the chain refuses on every repeat stays open until a person resolves it (as B-04c); a card frozen after a send was prepared does not stop that send. Obligations: the Amoy adapter must move all tokens of a request in one transaction, check on chain that `from` owns them, and report FAILED only when nothing moved; a future transfer of a single opened card must wait for its pack's transfers to be CONFIRMED and use the same TRANSFER_PENDING guard.

### Decision D-07 (2026-12-12): events, visibility and notifications

**Decided by the owner in chat (recommended option A).**

| Question | Decision |
|---|---|
| Transport | **Postgres transactional outbox** written in the domain transaction (E-01), dispatched by an in-process poller (E-02). The event contract (id, type, version, aggregate id, correlation id) stays transport-neutral. |
| Delivery | **At least once**, with consumers idempotent by event id. A failed delivery never changes business state. |
| Retention | Published outbox rows are purged after 30 days (configurable). Audit events are kept as long as compliance requires (period to confirm with legal). The history projection is kept, since it can be rebuilt from events. |

| Audience | Sees |
|---|---|
| Public | Only issuance and ownership facts that are safe to show |
| Collector | The timeline of their own ADCs |
| Brand | Its own ADCs, without collector personal data |
| Support | Limited access, audited |
| Compliance | Everything |

Sealed-pack contents stay hidden from every audience (PK-04).

**Outbox (E-01, built).** `collectb-outbox` owns `outbox_event` and `OutboxWriter.append(type, aggregateId, payload)`, which only runs inside the caller's transaction, so an event exists exactly when its change does. An event type is a dotted name plus an integer version; a removed, renamed or re-meant field needs a new version. Every request gets a server-made correlation id (`X-Correlation-Id`, client values ignored). Events are thin (ids and states), at most 8 KiB, and never carry secrets, payment or personal data, or anything about what a sealed pack holds; each producer pins its event's fields with a test. Nothing produces events yet (PK-31 will be first). 

**Outbox publisher (E-02, built).** `OutboxPublisher` polls due, unpublished rows (oldest first, one event per transaction, `FOR UPDATE SKIP LOCKED`, so several instances never handle the same event at once) and hands each to every `OutboxConsumer` bean that lists its type and version. For each consumer it first records a receipt (`outbox_receipt`, keyed by consumer name and event id) in the same transaction as the consumer's own work, so a repeated delivery of an event a consumer already handled is skipped, and the consumer's database changes commit with the receipt or not at all. If any consumer throws, the whole transaction rolls back (no consumer keeps changes for that event), then the attempt count goes up, `next_attempt_at` moves out by a doubling delay (5 s, up to 15 min) and `last_error` keeps only the consumer name and exception class. After 10 attempts the row is parked (`dead_at`, logged at error level) and is not retried; it stays for an operator. An event whose type and version no consumer lists is left untouched until one does (so a deploy that adds a consumer picks up older rows). Published rows and their receipts are purged after 30 days (`collectb.outbox.retention`); parked rows are kept. Timer settings are under `collectb.outbox.publisher.*` (`enabled`, `poll-interval`, `batch-size`, `max-attempts`, `base-backoff`, `max-backoff`). Any failure while delivering an event (a consumer's exception or Error, a receipt or commit error) counts as an attempt, so one bad event cannot block the queue; only the exception class is stored and logged, never a message or stack. Consumer names are lower case words with hyphens, at most 100 characters. Events of a type no consumer lists stay unpublished and are not purged (kept until a consumer exists; add a retention for them if one ever lingers). Consumers run on the scheduler thread with no user, so they must not rely on a security context. A consumer acts as a system actor and re-derives scope and ownership from its own module by aggregate id; it never trusts a payload field for authorization. Anything a consumer does outside the database (a provider call, a message) can repeat after a crash, so it must be idempotent by event id itself. The loop chose the numbers above (the card gave none); no consumer exists yet, so nothing is delivered until PK-34 and the audit and notification work add them.

### Decision D-09 (2026-12-17): MFA factor and step-up rules

Taken by the loop on the recommended option, on the owner's instruction to apply it; the one departure is the build order, noted below.

- **Factor.** Passkeys (WebAuthn) are the primary factor and an authenticator app (TOTP, RFC 6238) the supported fallback. TOTP is built first (M-01, M-02) because it needs no browser API and no device support; passkeys follow as their own card, using the existing `PASSKEY` credential type. Email OTP is not a factor: it may appear only inside an admin-approved recovery flow. SMS is not offered. A factor that is not enrolled can never satisfy a step-up.
- **Validity.** A step-up is good for 10 minutes (`collectb.identity.step-up.validity`, configurable). Resource servers judge it by the time the second factor was verified, not by the age of the token. The highest-risk operations may ask for a fresh step-up each time.
- **Operations that require it.** Template approval, publish and retire (built); pack review, publish and refund (built through the catalog rule); ADC issuance and cancel; wallet freeze, recovery and custody changes; role and permission administration and privileged role assignment; brand activation, suspension and revocation; service-account creation and management; configuration changes. Each one is switched on by its own card (M-04 and the issuance cards), not by this decision.
- **Never in tokens, logs or responses:** factor secrets, recovery codes, submitted codes. Secrets are stored encrypted.
- **Unchanged.** The development-profile bypass stays development-only and startup fails if it is on under `prod`/`production`.

### Authenticator app factor (M-01, built)

A user enrolls one authenticator app (TOTP: HMAC-SHA1, 30 s, 6 digits, one step either side allowed) on their own `identity_credential` row of type MFA_FACTOR; the changeset 001 gained `secret_ciphertext`, `secret_key_id`, `last_used_step`, `failed_attempts` and `locked_until`, and `mfa_recovery_code` holds hashed single-use codes (edited in place, pre-release rule). The secret is sealed with AES-256-GCM, authenticated with the credential and user ids, under `collectb.identity.mfa.encryption-key` (base64, 32 bytes); the development key is public and startup fails under `prod`/`production` with it or with no key. Production target: a key wrapped by a KMS, with key rotation by `secret_key_id` (not built). Self-service API, bearer token, the user is the one in the token: `GET /api/v1/me/mfa`, `POST .../totp/enrollment` (secret and `otpauth://` URI, once, `no-store`; replaces a pending or disabled enrollment, 409 if one is active), `POST .../totp/enrollment/confirm` `{code}` (activates and returns 10 recovery codes, once), `POST .../recovery-codes` and `DELETE .../totp` (both need a token issued after a second factor). `MfaFactorService.verify` is the one place a code is checked (M-02 uses it): a code or recovery code is accepted once (`last_used_step`, `used_at`), five wrong ones in a row lock the factor for 15 minutes (a correct code then also fails), a user's calls are serialised on the user row, and a wrong code and a lock get the same answer. The password credential's `mfa_enabled` follows the factor, so the existing `mfa_required` claim is right. Not built: an admin reset of a lost factor (card), passkeys (card), notification on enrollment, KMS.

### Step-up challenge and the token strength claim (M-02, built)

A client asks for a second factor with `acr_values=mfa` on `/oauth2/authorize`. `StepUpAuthorizationFilter` (in the authorization server chain, before the authorization filter) sends a signed-in session that has no fresh factor to `GET /mfa` after saving the request; `prompt=none` with `acr_values=mfa` is answered with a plain 400, never a redirect to the client. `POST /mfa` (CSRF-protected, needs the password session) checks the code with `MfaFactorService.verify`; on success it changes the session id and replaces the session's `PlatformUserPrincipal` with a copy carrying `mfaVerifiedAt` (epoch second), then returns to the saved request. The principal is stored with the authorization, so the code-to-token step sees it. Token claims (`JwtClaimsCustomizerConfig`): without a fresh factor `auth_strength=pwd`, `amr=["pwd"]`; with one `auth_strength=mfa_pwd`, `amr=["pwd","otp"]`, `mfa_at=<epoch second>`, and `exp` is clamped to `mfa_at` + window. `mfa_at` is never renewed: a later silent request carries the original time and falls back to `pwd` after the window. Resource servers (`CatalogStepUpAuthorizationService.hasRecentStepUp`, `MfaStepUp.isFresh`) require `auth_strength` in {mfa, mfa_pwd} and `mfa_at` within the window (5 s skew); the age of the token is irrelevant, and a token without `mfa_at` is not accepted. Window: `collectb.security.step-up-window`, default `PT10M`. The development bypass and its production guard are unchanged, and the REST login (`/api/v1/auth/login`) still issues `pwd` only. Claims are issued only to a request that carried `acr_values=mfa` (a later request in the same session without it gets `pwd`); the window must be above zero and at most 15 minutes. The portal prompt that sends a user to `/mfa` when a 403 asks for a second factor is M-03.

### Step-up for platform administration (M-04, built)

Creating and editing accounts, assigning and revoking roles (including a Brand Admin changing their own brand's team), creating, editing, granting and revoking roles and permissions, and changing a brand's licence status need a fresh second factor (`adminStepUpPolicy`, the catalog MFA rule including its development-only bypass). All role assignments count as privileged: there is no lighter path for non-privileged roles. Reads, brand creation (a DRAFT brand) and commercial terms are unchanged. Service accounts have no separate operations yet; they are covered by account creation and editing. The portal shows the step-up prompt on the pages that make these changes and leaves their buttons visible.

### Step-up hardening (M-07, built)

The factor lock doubles with each further lock until a code is accepted: 15, 30, 60 minutes and so on, up to 24 hours (`identity_credential.lock_count`). `POST /mfa` is also throttled in memory, 10 submissions per user and 1000 per address (for IPv6 per /64 network, SEC-09) in 5 minutes (429); counts are per instance. The address limit is a high backstop because the portal proxies share one address until they are named in `collectb.web.trusted-proxies`, which has conditions (SEC-06 below). Known and accepted for now: someone holding the password can keep the owner locked for up to 24 hours, and there is no reset path. A lock and a recovery-code use are logged and recorded as outbox events `identity.mfa-factor-locked` and `identity.mfa-recovery-code-used` (ids and counts only); no audit or notification consumer exists yet, so nothing is delivered. Tokens from the authorization server carry `acr` (`mfa` or `pwd`), and a renewal only gets the `mfa` claims while the factor is still active; tokens already issued run to their expiry. Open: how the first enrollment of a privileged account is controlled.

### Decision PK-24 (2026-12-13): packs are a set, a card count and rarity odds

**Decided by the owner in chat.** Picking templates one by one does not scale to sets with hundreds per rarity, so a pack is defined in general terms and drawn when a collector buys it: it takes all its cards from **one collection set**, has a card count, and each slot says which rarities it can give, **with odds**. Every brand has its own rarity list. This replaces the slot model of PK-01 (explicit template pools).

Defaults applied with it (chosen while building, for the owner to confirm):

- A brand's rarities are an ordered list (`rarity`, PK-24) that only Brand Admins change. A template picks one; a template without a rarity is never drawn. A rarity cannot be renamed once a template in review, approved, published or retired uses it, nor deleted while anything uses it.
- **Odds are never changed to keep a pack on sale.** Each rarity needs at least as many templates as cards that could come out as it (the sum of the slots that offer it); when stock falls below that, the pack is sold out.
- The templates are **frozen at publish** (`pack_template`): cards published later do not join a pack. Pack approval therefore covers the set and the odds, not the exact card list: cards published between approval and publish are included. A retired template leaves the draw while enough remain.
- Limits: 20 slots, 10 rarities per slot, 50 cards per pack, 5000 templates per published pack (`collectb.pack.max-pool-size`). Odds are stored in basis points.

### Pack definitions as built (PK-11, PK-12, 2026-12-12; slot model PK-25)

**Decided by the owner in chat:** an approved but unpublished pack may be withdrawn to draft and is then reviewed again; a pack holds at most 50 cards; packs are priced in USD only (`collectb.pack.allowed-currencies`, `collectb.pack.max-size`). Both cards were built together.

- **API:** `/api/v1/brands/{brandId}/packs`. Permissions `PACK:*`: viewers read; editors also create, edit, delete drafts, submit and withdraw; brand admins also approve, publish and retire. Review, publish and retire need MFA under the Catalog rule.
- **Versions:** update, review and publish state the version the caller saw; a stale one is a 409.
- **Content:** name, price, sale window, `collectionId`, `cardCount` and slots of `{itemCount, options: [{rarityId, weightBp}]}`; each slot's weights add up to 10000 and the slot counts to the card count.
- **Validation:** the set is the brand's and published, the rarities are the brand's, and the set holds enough published templates of each rarity. Publish also needs an open sale end, an active brand and enough of them with a free serial. That stock check is a snapshot: checkout (offerability) re-checks.
- **Ports:** `PackCatalogPolicy`, `PackBrandPolicy`, `PackStepUpPolicy`, implemented in platform-api over Catalog (`CatalogSetService`, `TemplateAvailabilityService`) and ADC (`templatesWithFreeSerial`).
- **Known limit, as in Catalog:** independent review excludes only the creator and the last editor, so an earlier editor can approve after someone else saves.

**Portal (PK-13, PK-25).** `/brands/:brandId/packs` drives the whole lifecycle: set, card count, slots and odds in percent, with the set's published count per rarity. `/brands/:brandId/rarities` holds the rarity list. Edition stock is checked at publish; the portal shows no live stock.

**Offerability (PK-20).** `PackOfferabilityService` in `collectb-pack` answers, without authorization of its own, why a pack can or cannot be offered now: `OFFERABLE`, `NOT_PUBLISHED`, `OUTSIDE_SALE_WINDOW` (start inclusive, end exclusive), `BRAND_INACTIVE`, `TEMPLATE_UNAVAILABLE` (the collection set is no longer published) or `SOLD_OUT` (a rarity has fewer frozen, still published templates with a free serial than the cards that could come out as it). Held serials are not free, so holds reduce availability. The answer is advisory: PK-21 must re-check inside the hold transaction, lock the pack against a concurrent retire and treat the serial claim as the real stock check. Note that a counter edition consumes its serial at claim and release does not return it.

**Checkout hold (PK-21).** `CheckoutHoldService` in `collectb-commerce` holds one pack per idempotency key: internal only, so PK-31 must take the buyer from the token. One transaction: per-buyer advisory lock, replay of the key, eligibility and hold limit, `lockOffer` (the definition is locked `FOR SHARE`, so a retire waits), brand terms, then ADC's `PackHoldService` reserves a serial for every card (`pack`, `pack_slot_item`, `edition_serial.pack_id`), all or nothing. Contents never leave ADC. Cancel, fail and the 30-second expiry job release in the order: purchase order, pack, serials; PK-31's fill must lock in the same order.

Defaults the loop chose, for the owner to confirm: at most 3 open holds and 10 unpaid holds started in 24 hours per buyer (both configurable; the daily limit bounds hold-and-cancel hoarding and the loss of counter serials, but not a buyer with several accounts); a brand without contract terms holds for the default 10 minutes and PK-31 must refuse payment until terms exist; a retire does not end an open hold, and PK-31 must refuse payment for a suspended brand; counter editions do not get released numbers back (D-01 allows gaps); a repeated key returns its order even after it expired; one pack per hold.

**The draw (PK-22, odds by PK-25).** `SecurePackDraw` (`hmac-sha256-weighted-v2`) takes a 32-byte `SecureRandom` seed and one HMAC-SHA256 stream per slot. For every card a number below 10000 picks the rarity by cumulative weight, then a uniform pick takes one template of that rarity that the pack does not already hold; one without a claimable serial is skipped and another of the same rarity drawn. A rarity that runs out fails the hold as sold out. `pack_draw` keeps the seed, the skipped templates and the SHA-256 of the canonical input, which is stored once in `pack_draw_input`; a checker parses it, puts it back in canonical order and verifies the hash. Only the seal check reads these (the audited break-glass role of PK-04 is still to be built), and database access can see them.

**The seal (PK-23).** Owner's choice, 2026-12-13: a keyed HMAC with the key outside the database, plus write-once tables. At hold time `PackDrawSeal` computes HMAC-SHA256 (format 1) over the pack, its definition and brand, the order and buyer it was held for, the algorithm, seed, stored input text, skipped templates and every item (position, slot, template, serial), and `pack_draw` keeps the key id and tag; the hold then reads its own rows back through `SealedPackReader` and fails if they do not match. `SealedPackReader.verifiedContents(packId, orderId, buyerCollectorId)` is the one way code may read a pack's items (a convention, not an enforced boundary): it locks the pack and throws on a missing, malformed or changed record. PK-31's fill and open call it in their own transaction, use what it returns, and check status and reserved serials themselves; because a cancelled order can be revived in the database, payment must be confirmed with the provider (order id and amount), not taken from the order's status; an `UNKNOWN_KEY` is usually a missing key (alert, then retry a limited number of times, because a changed key id looks the same), every other reason is an incident and the pack is not filled. Triggers refuse UPDATE, DELETE and TRUNCATE on `pack_draw`, `pack_draw_input` and `pack_slot_item` (so PK-31 links items to ADCs in its own table), and the foreign keys to `pack` are `RESTRICT`.

*Keys.* Production sets `COLLECTB_ADC_PACKSEAL_ACTIVEKEYID` and `COLLECTB_ADC_PACKSEAL_KEYS_<ID>` (base64, at least 32 bytes) from its secret store; startup fails without a usable key in every profile. A retired key stays configured while an unopened pack uses it. Development generates `~/.collectb/pack-seal-dev.key`, which prod/production refuse to use; a key file and real keys together stop startup, so a deployment that runs as development by mistake fails instead of using a generated key.

*Limits.* Nothing is detected until something calls the check, and today only the hold does. The key holder (the application host, the secret store) can forge. Tampering is detected at fill or open, not prevented, and whoever owns the tables can switch the triggers off: Liquibase's login, not the application's (PK-26). A leaked key needs more than rotation, as old-key tags stay forgeable. Nothing before the hold is protected: forged `pack_template` rows, odds or stock bias a draw that is then sealed faithfully. `skipped` is proven unchanged, not proven true. Pack status, order status and payment are not sealed, nor is serial state (`edition_serial`, `edition_counter`), so a rewound counter can put one serial in two packs that both verify. The tag proves nothing to a brand or collector, and database readers still see contents.

**PK-31 obligations.** Before checkout is exposed: take contents only from `SealedPackReader` (above), protect the frozen `pack_template`, odds and stock from being changed before a hold, limit who can read `pack_draw` and `pack_slot_item`, and publish to collectors the odds of every slot and that templates of a rarity are picked evenly among those in stock, the frozen list and the last serials included. PK-31 must not let an order be cancelled or expired while a payment may still be captured, and must re-check the buyer's eligibility, the brand and the templates before taking payment. Before checkout is exposed, PK-31 must also reassess hoarding through several accounts and rate-limit the endpoint. PK-31 also has to void the payment of an expired order and never fill it late, and no API may show live per-template stock, which would reveal held contents. A known limit to measure first: a hold locks the counter rows of every counter edition in the pack's pool (up to 5000), so checkouts drawing from one set queue behind each other.

### Decision PK-01 (2026-12-05): pack slot rule model

**Decided by the owner in chat** (epic E13, packs and primary purchase):

| Question | Decision |
|---|---|
| Slot model | *Superseded by PK-24 (2026-12-13): slots give rarity odds over one collection set.* **Fixed counts** for the first version: every pack of a definition has the same makeup (e.g. 6 common + 3 uncommon + 1 rare), each slot count drawing from a pool of published templates. The availability check is therefore exact. |
| Extensibility | The slot rule is an extensible type, so probability slots (e.g. a last slot drawn 85% rare / 12% epic / 3% legendary) can be added later without changing hold, fill or mint. With the no-fallback rule, a probability slot would then need a worst-case availability check. |
| Duplicates | No duplicate template inside one pack. |
| Disclosure | The pack makeup (and odds, if probability slots are added later) is shown to collectors before purchase. Whether it is legally required per country is checked in PK-06. |

### Decision PK-02 (2026-12-05): brand commercial terms

**Decided by the owner in chat (all four recommended options).** Terms are part of the brand's contract with the platform, owned by `collectb-brand` (see PK-03) and read by commerce through `BrandCommercialTermsPort.termsAt(brandId, instant)`.

| Field | Decision |
|---|---|
| Checkout hold duration | Default **10 minutes**, allowed range 5 to 30 minutes, per brand. Must be longer than the payment flow including 3-D Secure redirects. |
| Platform fee | **Percentage of gross** per brand. The platform pays the payment provider's fees out of its share. The percentage value comes from the brand contract; no platform-wide number is fixed yet. |
| Payout | Default **monthly**, with a **minimum payout threshold** and a **14-day reserve** against refunds and chargebacks; all three configurable per brand. Payout currency and threshold amount come from the contract. |
| Who edits | **Platform admin only.** Brand admins read their own brand's terms and never another brand's. |
| Versioning | Versioned with effective dates; a sale keeps the terms in force when it was made. **Per brand only**; no per-pack overrides. |

To revisit with PK-60 (real provider fees, payout capabilities) and PK-06 (legal constraints). Payouts stay accrual-only with a mock execution until the production provider (PK-61).

### Decision PK-04 (2026-12-05): sealed pack representation

**Decided by the owner in chat (all four recommended options).** Must stay consistent with D-04 (what is anchored on-chain) and D-05 (custodial wallets, platform-only transfers), both decided 2026-12-12.

| Question | Decision |
|---|---|
| What exists while sealed | The ADCs, their ownership records and their tokens all exist from payment: owned by the buyer and minted in one batch per pack. A pack record (`pack_status` SEALED/OPENED, in `collectb-adc`) gates visibility until the owner opens it. |
| On-chain privacy | Tokens are minted with a generic placeholder metadata URI and a **salted** issuance hash (per-ADC secret salt, so the hash cannot be matched against known templates). On open the platform reveals the real metadata and the salt once, then the metadata is frozen. Token ids are global and sequential and do not reveal the template. |
| Transfer of a sealed pack | The ownership ledger moves all ADCs of the pack to the new owner in one atomic transaction; the on-chain transfers go as one batch, pending until confirmed. Platform custodial wallets only (D-05 recommendation). |
| Who may see contents | Nobody while sealed: not the owner, brand or operators. Only the audited break-glass role may read the draw record, for disputes. Brands see sales counts only. |

Consequences for other tasks: the contract interface (B-06) needs a one-time reveal that freezes metadata, and the hash format (D-04, A-10) needs a per-ADC salt kept off-chain and out of every sealed-pack API, event, log and export. PK-32 (sealed state and open flow), PK-33 (transfer) and PK-34 (mint batch) build on this.

**Card metadata (CAT-09), decided by the owner on 2026-12-20, built on 2026-12-21.** The "real metadata" revealed on open is a file the platform generates: one per card, from the approved template, when the card is issued, including its serial number. It follows the ERC-721 metadata shape (name, description, image, attributes), is stored write-once through `MediaStoragePort` and hashed server-side (SHA-256 over RFC 8785 canonical JSON, as in D-04). Brands no longer enter a metadata URI or hash, and both fields leave the template. The file is public over HTTPS once the card is revealed, holds no personal data, and neither it nor its address may be reachable or guessable while the pack is sealed. Built as follows. `collectb-adc` owns the table `card_metadata` (one row per card: a 32-byte random `public_token`, the storage key, the file hash and size, written once by a trigger) and the generator; the template facts come in through the port `CardTemplateFactsPort` (catalog adapter in platform-api, PUBLISHED or RETIRED templates only) and the file goes out through `CardMetadataStore` onto `MediaStoragePort` in a private area of the brand (`brands/{brandId}/private/...`, never a media asset). Two phases: the intent row (with the token) is written in the transaction that creates the card (`PackFillService`), the file after the commit (job `CardMetadataJob`, and also just before a pack mint). **Mint gate:** a pack mint attempt waits, still `PENDING`, until every card of the pack has its file; a card cannot be minted without it. The file is `{attributes, collectb:{adcId, brandId, hashVersion, serial, templateId}, description, image, name}` in RFC 8785 canonical JSON; its SHA-256 is the recorded hash (the issuance hash of D-04 is separate and salted; the file carries no salt). Attributes are Rarity, Serial, Edition size, Collection and the template traits, with no brand name; the description is the collection's description (fallback `<name> from <collection>`). It is served at `GET /api/v1/card-metadata/{token}` (public, no sign-in): 200 only when the token is well-formed, the file is written, the card is ISSUED and its pack is OPENED (or it has none); every other case is the same 404 with `no-store`, so a sealed pack's files cannot be told apart from nothing. A card's file stays served after a later burn if its pack was opened. The image is the permanent CDN address of the template artwork; development falls back to the public catalog media route. The contract base URL is a dedicated host mapped to that route (continuity, D-10). `metadataSchemaVersion`, `metadataUri` and `metadataHash` are removed from the template. If a file is stuck, `card_metadata_stuck` is logged after five minutes.

### Decision PK-05 (2026-12-05): refunds and chargebacks

**Decided by the owner in chat.** Base rule from the pack flow discussion: a refund is allowed only for a **sealed** pack still owned by the **original buyer**; it is a safeguard, never a normal path. After opening or transfer it is not offered.

| Question | Decision |
|---|---|
| Serials | **Retired**, leaving a gap in the numbering. Consistent with D-01: a confirmed serial is never reused. |
| Tokens and ADCs | ADCs voided, registry entries marked `REVOKED`, tokens **burned** on-chain (pending until confirmed). History stays visible on-chain and in the audit log. |
| Refund order | (1) lock the pack and void the ADCs in the ownership ledger in one atomic transaction (authoritative); (2) refund the payment through `PaymentPort`; (3) burn the tokens asynchronously with reconciliation. The collector never waits for the chain. Every step is idempotent and persisted before the external call. |
| Provider fees | Borne by the platform (follows PK-02). |
| Chargebacks | **The platform bears the loss** for the MVP. The ADCs of the disputed sale are frozen; brand payouts are not affected. The draw record and audit trail are kept as dispute evidence. |

Open: whether consumer-law withdrawal rights (PK-06) require refunds that the sealed-only rule would deny, and the chargeback process of the chosen provider (PK-60). Feeds PK-35 (refund safeguard) and PK-41 (payout reversal). The ADC status used for a voided ADC must be added to the D-02 state machine when PK-35 is built.

### Decision PK-06 (2026-12-05): legal and compliance scope for pack sales

**Business decisions by the owner in chat:** launch market **United States**; the **platform is the seller of record** (merchant-of-record style: receipt and tax duties with the platform, brands paid out separately, the seller recorded on every transaction); collectors confirm their **age** and a configurable **country/state block list** is checked at checkout (PK-63); the owner **will consult a lawyer before real money is accepted**. Mock payments stay unrestricted; **PK-61 (production payment adapter) must not go live until counsel signs off this list.**

**Questions for counsel** (drawn from general knowledge, not verified, not legal advice):

| Area | What to ask |
|---|---|
| Chance and prize law | Paid packs with random contents of tradable items can be treated as gambling, a lottery or an illegal sweepstakes in some US states when there is payment, chance and a prize of value. Which states need blocking or design changes (guaranteed minimum content, no cash-out, odds disclosure)? Does resale by bids between collectors (requested 2026-12-27) change the answer? |
| Sales tax | Digital goods are taxed differently by state; as seller of record the platform collects and remits. Which states, and does the payment provider or a tax service handle it? |
| Sales between collectors (added 2026-12-27) | When a collector buys a single card from another collector: who is the seller on the receipt, the platform or the collector who sells? Who collects and pays sales tax, and must the platform report what sellers earn? The platform earns nothing on these sales but holds the seller's money until they withdraw it. |
| Money handling | If the platform holds money on behalf of brands, state money-transmitter rules may apply; a provider with built-in split payouts may avoid this (PK-60). Brand onboarding checks (KYC/KYB) and sanctions screening. |
| Digital assets | Whether tradable ADCs on a public chain raise securities or other regulatory questions, and what custodial wallets imply. |
| Consumers | State consumer-protection and refund-disclosure rules, advertising of odds, terms of service, privacy, and children's data rules for under-13 or under-18 users. |
| Disputes | Chargeback handling and record-retention periods (PK-05, PK-60). |

Design consequences already taken: the seller is stored on every transaction (PK-30), age and country/state restrictions are enforced at checkout (PK-63), the pack makeup is shown before purchase (PK-01), and production payments are gated on counsel's sign-off (PK-61). Counsel's answers belong in this section when they exist.

### Research PK-60 (2026-12-05): production payment provider

**Status: research and recommendation only; the provider is not chosen.** Sources are public provider pages found through web search on 2026-12-05; regional and dated versions of the policies differ, so every claim below must be confirmed in writing with the provider before any contract. Vendor marketing and blog claims are marked as such. Not legal advice (see PK-06).

**The main risk is acceptance, not integration.** Packs with random contents of digital collectibles tied to tokens sit in the categories payment providers screen hardest: NFTs, chance-based prizes and virtual items with value. A provider can decline, or later suspend, a business that its policy does not clearly allow.

| Candidate | What the research found | Fit |
|---|---|---|
| **Stripe (Connect)** | Its restricted-businesses list names *secondary* NFT sales, and says the gambling restriction can reach games of chance with cash prizes, sweepstakes and similar; I found nothing that addresses *primary* NFT sales or loot-box style packs. The list is stated to be non-exhaustive, and restricted businesses can sometimes be supported with explicit prior approval. Its marketplace model "separate charges and transfers" takes the payment on the platform account, then transfers each brand's share; Stripe fees, refunds and chargebacks are debited from the platform balance, and the platform fee is collected by transferring less to the brand. | Best technical match to our decisions: platform is seller of record (PK-06), platform bears provider fees (PK-02) and chargebacks (PK-05), brands paid by transfer. Needs written approval for this exact business first. |
| **Adyen for Platforms** | Marketplace product with managed or custom payout timing; its restricted and prohibited list applies to platform models and extends to sub-sellers. The search did not show how NFTs or digital collectibles are classified. | Enterprise-oriented and capable; confirm classification and minimum volumes with sales. |
| **Checkout.com** | Its eligibility page lists NFTs and marketplaces among the categories it assesses as restricted or prohibited; restricted ones need extra due diligence. The tier could not be confirmed. | Possible after due diligence; confirm in its declined-lines-of-business policy. |
| **PayPal / Braintree** | The acceptable use policy restricts gambling (lotteries, contests, sweepstakes) and virtual currency or credits that can be monetized; PayPal's policy defines digital currency to include NFTs. No standalone NFT ban was found. | Chance-based and tokenized content make this the riskiest of the large providers. Useful later as an extra payment method, not as the first provider. |
| **Merchant-of-record services (e.g. Paddle)** | No policy text naming NFTs or digital collectibles was found. Several comparable services (Polar, Creem) list NFT and crypto products as prohibited. Paddle's policy restricts marketplaces that let non-Paddle sellers sell. | Unlikely to fit: we have brands as sellers and tokenized goods. |
| **Specialist high-risk processors** | Vendor and third-party claims (unverified): higher rates (for example about 3% plus 25 cents against about 2.6% plus 10 cents for standard accounts) and rolling reserves of up to about 10%; some NFT-focused guides advise keeping at least two acquiring relationships. | Fallback if the mainstream providers decline; weaker brand-payout and platform features, higher cost. |

**Do not send the description below as it stands (2026-12-27).** It says there is no resale at launch, and the owner has now asked for bids between collectors ([collector-trading.md](collector-trading.md)).

**Recommendation**
1. **Approach Stripe first** with a precise written description of the business: a primary sale of a sealed pack of digital collectibles with fixed price, contents shown in makeup, platform as seller, custodial wallets, no cash-out, no resale at launch (resale deferred). Ask directly whether this is allowed, restricted or declined, and ask for prior approval in writing. Do not start any production integration before the answer.
2. **In parallel, start a conversation with Adyen or Checkout.com** as the second acquirer; do not rely on a single provider.
3. **Keep the mock provider until the legal review (PK-06) is answered**; the `PaymentPort` stays provider-neutral so a different provider only means a different adapter (PK-61).
4. Design points to carry into PK-30 and PK-61: authorize at hold time and capture on fill if the provider supports it (not verified in this research); keep a provider-neutral payout model since a brand in one country may need a different payout path; US launch means platform and brands in the same region at first (Stripe notes cross-region payouts are special).

**Owner decision (2026-12-05): approach Stripe first.** This only chooses who to ask for approval; the provider is not final until Stripe answers in writing and counsel signs off (PK-06). The mock provider stays until then.

**Still open for the owner:** who contacts Stripe (an account approval needs the legal entity and a business description); which second acquirer to approach in parallel (Adyen or Checkout.com); and whether a high-risk processor is an acceptable fallback despite higher fees and reserves.

**Sources** (verify before relying on them): [Stripe restricted businesses](https://stripe.com/us/restricted-businesses/), [Stripe restricted-business FAQs](https://support.stripe.com/questions/restricted-business-list-faqs), [Stripe Connect separate charges and transfers](https://docs.stripe.com/connect/separate-charges-and-transfers), [Adyen restricted and prohibited list](https://www.adyen.com/legal/list-restricted-prohibited), [Adyen for Platforms](https://docs.adyen.com/platforms), [Checkout.com eligibility](https://support.checkout.com/hc/en-us/articles/15260165363602-Check-your-eligibility-to-become-a-customer), [Braintree acceptable use policy](https://www.paypal.com/legalhub/braintree/acceptable-use-policy), [Paddle prohibited products](https://www.paddle.com/help/start/account-verification/what-am-i-not-allowed-to-sell-on-paddle), [high-risk merchant accounts for digital collectibles (third-party blog)](https://www.thefinrate.com/high-risk-merchant-accounts-in-2026-for-nft-marketplaces-digital-collectibles/).

### Decision PK-03 (2026-12-05): module placement for pack purchase

**Decided by the owner in chat after an architect review** (epic E13). Primary pack sales only; marketplace, resale and trading stay deferred. Money is a Commerce responsibility, not Brand's.

| Module | Owns |
|---|---|
| `collectb-pack` (new) | `pack_definition`, `pack_slot`, `pack_slot_rarity`, `pack_template` (PK-25: a collection set, slots with rarity odds, templates frozen at publish); the same independent-review and MFA lifecycle as templates; the offerability check ("can every slot be filled?") behind a port. Owns no pack instances or serials. |
| `collectb-commerce` (new) | `purchase_order` (hold with expiry, idempotency key, state), `payment_attempt`, `payment_webhook_event` (dedupe on provider event id), `transaction`, `settlement_record`, append-only `brand_payout_accrual`; the purchase orchestration; `PaymentPort` with the **mock adapter in this module** (the production PSP adapter later in platform-api). |
| `collectb-adc` (extended) | `pack` and `pack_slot_item` (the hidden contents), pack status HELD/SEALED/OPENED; bulk "reserve N serials across templates" on the D-01 pool; "create ADCs from held reservations". Pool ownership stays with ADC. |
| `collectb-brand` (extended) | Versioned `brand_commercial_terms` (effective-from, hold duration, fee, payout schedule), exposed through `BrandCommercialTermsPort.termsAt(brandId, instant)`. |
| `collectb-catalog` | Unchanged. |

Ports: `PackDefinitionPort` and `PackSlotTemplatePolicy` (pack), `PackInventoryPort` hold/release/finalize (commerce, implemented by an ADC-side adapter in platform-api), `PaymentPort` (commerce), `BrandCommercialTermsPort` (brand), `PackSealedOwnershipPolicy` (refund check). **The batch-mint port may live in `collectb-adc` until the blockchain module (B-01) exists, then moves.** Dependencies: commerce uses the others only through ports; adapters in platform-api; no cycles.

Flow: checkout runs in one transaction (idempotency key, offerability, terms, hold that reserves exact serials and draws the hidden contents), then `PaymentPort.authorize`. A confirmed payment (deduplicated by provider event id) finalizes the pack, captures, writes transaction, settlement and accrual and an outbox row requesting one mint batch. Expiry or failure releases the serials and voids the payment. Pack finalization uses the ADC module's internal create-ADC-from-reserved-serial routine, not the A-12 issuance request.

Defaults recommended by the architect and applied unless the owner objects: "no duplicate template per pack" is enforced at definition time and at draw time; cross-module references are foreign keys on UUID columns only, never JPA joins (as in D-02).

Risks to handle in the build tasks: holds tying up scarce serials (expiry sweeper, cap on holds per buyer); webhook versus finalize race (order-row lock and state guards); partial batch-mint failure (rule for the pack's mint status); the order of void, refund and burn after capture is not yet specified (PK-05).

## History and timeline visibility

- History/Timeline is a read model assembled from ownership records, transactions, blockchain events, marketplace activity, passport versions, registry updates, and audit events. It is never the system of record.
- Four views: ADC history, transaction history, collector history, Digital Passport timeline (curated: authenticity, ownership milestones, display history, special events, Twin Pair status).
- `visibilityScope` is one of public, collector-only, brand-only, support-only, compliance-only. Collectors see public ownership and transaction history; support, brand admins, and compliance see operational/security events. Visibility is enforced when the timeline is served, not when events are written.
- The source catalogs *History / Timeline Service* as its own service with `HistoryEvent` (`subjectType/subjectId`, `eventType`, `sourceService`, `eventTimestamp`). Here it is a read-model module consuming outbox events (P7).

## Authorization requirements carried from the source

- Step-up (recent/MFA) authentication is required for template approval, ADC issuance, freeze, recovery, custody changes, and role administration; Brand activation/suspension/revocation, privileged role assignment, service-account creation, and configuration changes also require MFA and recent authentication. Today only Catalog review/publish/retire enforce MFA.
- `BRAND_EDITOR` prepares content and may submit for review but must never approve its own work, issue/mint/assign ADCs, administer users, or perform lifecycle actions; destructive operations are blocked once content is approved, published, referenced by an ADC, or needed for provenance.
- `PLATFORM_ADMIN` is not a superuser: no catalog authoring, ADC issuance, custody operations, blockchain submission, or asset-lifecycle actions. The source adds separation-of-duties roles — `PLATFORM_SECURITY_ADMIN`, `PLATFORM_COMPLIANCE_ADMIN`, `PLATFORM_OPERATIONS_ADMIN`, `PLATFORM_ASSET_OPERATOR` (freeze/recovery/burn under case-based dual approval), and a time-limited break-glass `PLATFORM_SUPER_ADMIN` — none of which exist yet. The permission catalog is version-controlled and deployed with the application, not created at runtime.
- Neither specified role includes ADC issuance and the source gives no `BRAND_ADMIN` specification; who may issue was decided in D-06 (a brand-scoped `BRAND_ISSUER`).
- Identity milestone acceptance includes "unauthorized cross-brand access is denied **and written to the audit trail**" and traceable sensitive identity events (actor, actor type, source, timestamp, object, correlation ID). They are recorded since E-04 (D-11 below); before it, those events (login, failed login, token issuance, role/permission changes, privileged access, access denial) were not persisted. What they will hold is decided in D-11 below.

### Decision D-11 (2026-12-30): identity audit events

**Chosen by the loop: the card's recommended option (A), with one change marked below. The owner can overrule it.** The table and its writer (E-03) and the identity events (E-04) are built. Platform administrators can read it through an API (E-05) and on a page of the admin portal (E-11). The lifecycle decisions in the last row are recorded since E-10.

| Question | Decision |
|---|---|
| Where | An append-only table `audit_event`, owned by a new module `collectb-audit`. No update or delete in the code, and a database trigger refuses both. The application's database login does not own the table, so it cannot switch the trigger off (PK-26). |
| How it is written | A change writes its audit row in its own transaction, so neither exists without the other. A failed login or a refusal has no transaction that commits, so it is written in one of its own. |
| Not through the outbox (changed) | The card proposed the outbox. Its events never carry personal data (D-07), and an audit row holds an IP address, so audit rows are written directly. |
| Later | A daily copy to storage that cannot be changed, once the retention period is known (question for the lawyer, D-07). |

| Event | Written when |
|---|---|
| `LOGIN_SUCCEEDED`, `LOGIN_FAILED`, `LOGOUT` | Somebody signs in, fails to, or signs out |
| `TOKEN_ISSUED`, `TOKEN_REVOKED` | With the client and the scopes, never the token |
| `MFA_ENROLLED`, `MFA_DISABLED`, `MFA_SUCCEEDED`, `MFA_FAILED`, `RECOVERY_CODE_USED`, `RECOVERY_CODES_REPLACED` | The second factor is set up, removed or used |
| `USER_CREATED`, `USER_STATUS_CHANGED`, `USER_RENAMED`, `PASSWORD_CHANGED` | An account changes; for a collector suspended, reinstated or closed by platform staff the object is the collector |
| `ROLE_ASSIGNED`, `ROLE_REVOKED`, `ROLE_PERMISSIONS_CHANGED` | With the role and the brand it applies to |
| `PRIVILEGED_READ` | Platform staff open somebody's personal data |
| `ACCESS_DENIED` | A signed-in user is refused, including for another brand |
| `BRAND_STATUS_CHANGED`, `TEMPLATE_APPROVED`, `TEMPLATE_PUBLISHED`, `TEMPLATE_RETIRED` | A brand gets another license status; a template is approved, published or retired. With the brand and the status before and after |
| `ADC_ISSUANCE_REQUESTED`, `ADC_ISSUANCE_RETRIED`, `ADC_ISSUANCE_CANCELLED` | A brand asks for a card to be issued directly, tries a failed one again, or gives it up (A-12). With the brand, the status and attempt before and after, and for a request the template and collector. The outcome of the mint is an event, not an audit entry |

**Fields:** event id, time, actor id and type (user, service, system, or unknown for a failed login, where only the account that was tried is known), source IP and user agent, action, object type and id, brand, outcome, correlation id, and the state before and after as ids and states only.

**Never stored:** passwords, tokens, codes, secrets, and names or e-mail addresses. A failed login for an unknown account is stored without what was typed, because people type passwords into the wrong field.

**The log (E-03, built).** `collectb-audit` owns `audit_event` (changelog 033) and `AuditWriter`, which has two methods and no others: `record` joins the transaction of the change and fails without one; `recordAlone` commits on its own, for failures and refusals. The writer adds the id, time, source and correlation id itself. Ids and states must look like one (at most 64 letters, digits and `._:-`), which keeps out e-mail addresses, free text and long tokens; it cannot recognise a password or a short code, so callers never pass one. Entries have no foreign keys, so they outlive what they are about. Triggers refuse update, delete and truncate, but not to somebody who owns the table. The application's own login does not (PK-26). The IP address is the one that connected: behind a proxy that is the proxy, unless `collectb.web.trusted-proxies` names it (SEC-06).

**Identity events (E-04, built).** One listener on Spring Security's own events records sign-ins, failed sign-ins, sign-outs (also through `/connect/logout`) and tokens for the login page and the login API alike; a request with a bearer token is not a sign-in. Changes to accounts, roles, permissions and the second factor are recorded in their own transaction. A filter records every 403 answered to a signed-in user after the CSRF check, whoever decided it, with the endpoint and the brand in the address, and passes the refusal on unchanged; an account turned away at the sign-in of the brand portal is recorded with that client. `PRIVILEGED_READ` covers platform staff opening the list of users, the users of a brand, another user, or a collector; the entry is written first.

- **When the log cannot be written:** no sign-in, no token, no change and no privileged read. A refusal stays a refusal, and the loss is logged.
- **Permission keys** must now be `RESOURCE:ACTION` in upper case, at most 64 characters, so that every one fits an entry. Creating a role, and creating, renaming and deleting a permission, is recorded as `ROLE_PERMISSIONS_CHANGED` too.
- **Not covered:** `PASSWORD_CHANGED` has no writer because passwords cannot be changed yet. `TOKEN_REVOKED` is ready but not used: the revocation endpoint is closed to public clients, and both portals are public. A request for something of another brand that is answered with "not found" is not a refusal and is not recorded.
- **Attempts refused by the sign-in limit (SEC-03):** only the first of each pause is recorded, with `reason: LIMITED`, because rows cannot be deleted.

**Sign-in limit (SEC-03, built; the details were chosen without asking the owner).** `LimitedAuthenticationProvider` puts `SignInLimit` around the one password check, so the login page and the login API share it.

- **Per account:** after 5 wrong passwords in a row no password is checked for 1 minute, then 2, 4, 8 and at most 15 after each further 5. Tries during a pause do not extend it, a right password clears the count it was typed under (see remembered browsers), and a day without tries clears it too. The account is what was typed, known or not, so the answer is the same for a wrong password, an unknown, closed or paused account. A refusal by the limit comes back faster, which shows the pause but not whether the account exists.
- **Per address:** 300 wrong passwords in 15 minutes, for public addresses only. A proxy with a private address stands for everybody behind it, where this limit would let one attacker shut out all. A portal server that reaches the API from a public address has the same problem, so before launch the proxies must be named in the setting below (SEC-06). Until then nothing stops one guess on each of very many accounts.
- **Known limits:** counts are in memory per instance and are lost on a restart. Somebody who keeps guessing can keep an account paused while they go on, except in browsers its owner used before (below); people already signed in are not affected. An attempt counts until its password is checked, so after four wrong ones a double click with the right one can show the error once.
- **Remembered browsers (SEC-05, built; the loop took the card's recommended option):** after a sign-in on the login page the browser gets a cookie with a random token, and `remembered_browser` (changelog 034) keeps its hash for the account. Wrong passwords from that browser are counted apart, so others who guess cannot keep the owner out there. The limit is the same, so a stolen cookie gives 5 tries before a pause, like anybody has, and stops working when the owner signs in there again, because each sign-in replaces the token. The limit per address does not shut a remembered browser out. Somebody who holds the cookie and guesses an e-mail address can tell from the time an answer takes whether the two belong together. The cookie signs nobody in, replaces neither the password nor the second factor, and is sent to `/login` only (`HttpOnly`, `Secure`, `SameSite=Strict`). Kept for 90 days after the last sign-in, at most 10 browsers per account and 5 accounts per browser. A token is always made by the API and never taken over from the browser. From a new browser, or after the cookies were cleared, the owner still waits out the pause. When passwords can be changed, that must forget the remembered browsers of the account.
- **One spelling:** the account is looked up by the same lower-case form the limit counts by, because the database folds some letters differently. A name no account can have, or an empty password, is refused without counting or recording it.
- **Registration (SEC-10, built; the loop chose the numbers):** at most 30 attempts an hour from one public address, whatever comes of them, then 429. It still says when an e-mail address is taken, which only confirming addresses by e-mail can change (SEC-07). A proxy with a public address that is not named (SEC-06) would make this one limit for all visitors. Known limits: failed attempts count too, so people behind one shared address (a mobile network, an event) can use up each other's; and somebody with many IPv6 networks gets a limit for each. Addresses in 100.64.0.0/10, which some cloud networks use inside, count as private here and for signing in.
- **An outage** sends the login page to `/login?unavailable`, which says so instead of calling the password wrong; the login API answers 503.

**Brand and template decisions (E-10, built).** `BrandService` and `CollectibleTemplateService` write their entry in the transaction of the change, so a decision that cannot be recorded does not happen. Setting a brand to the status it already has records nothing. Not recorded, because D-11 does not list them: creating a brand, asking for changes to a template, and decisions on collections and packs.

**The visitor's address behind our proxies (SEC-06, built, switched off; the loop took the card's recommended option).** `collectb.web.trusted-proxies` names the proxies of the deployment, as addresses or networks. Only from them is `X-Forwarded-For` believed, and of it only the last address that is not one of them. The sign-in limit, the second factor's address limit and the audit log then use the visitor's address. Scheme, host and port are not taken from the headers.

- **Empty by default:** nobody is believed. A host name, an unreadable entry or a network of everybody stops the start, and so does every setting that turns on Spring Boot's own forwarded-header support (the strategy or `server.tomcat.remoteip.*`): it believes every private address, and in Kubernetes it would turn itself on.
- **To do for the deployment, once the hosting is known:** every proxy named must be unreachable for visitors except through something that adds the address it sees itself. The collector portal's proxy (Next.js) adds nothing and passes on what the visitor sent. Standing alone in front of the API and named here, it would let anybody choose their address, and so escape the limit per address and put a false one in the audit log. It needs a load balancer in front that adds the address, and must be reachable only through it. The address it adds must be plain, without a port, or the limits per address stop working; the API then writes a warning to its log, at most every 10 minutes, and leaves the value as it is (SEC-09). Name single addresses rather than wide networks: every machine in a named network can choose an address. The API does not learn from these headers that a visitor used HTTPS; so the session cookie is `Secure` by setting, everywhere except in development (SEC-09). Redirects are relative, and the issuer's addresses and the OAuth protected-resource metadata (`/.well-known/oauth-protected-resource`, and the pointer to it in a 401) come from `collectb.oauth2.issuer-uri`, so none depends on the scheme of the request. Outside the development and test profiles the API does not start unless `collectb.oauth2.issuer-uri` and `collectb.card-metadata.public-api-url` are https addresses with a public host name (`PublicAddressGuard`, SEC-12). The portals' origins, to which a sign-in returns, are checked the same way, and a stored client with other addresses stops the start (SEC-13). An IPv6 address with a port but no brackets looks like a plain address and leaves no warning. Because the API sees plain HTTP there, it does not send the `Strict-Transport-Security` header either: the load balancer must.

**Error answers (SEC-04, built).** Every text the API answers with is sent as `text/plain` (`PlainTextAnswers`) unless JSON was asked for, never as HTML, and a parameter of the wrong type is answered with its name only (`InvalidValueResolver`, before any controller's own handler). Before this, a crafted link could put markup into an error page of our origin. `ErrorAnswersIT` tries every GET endpoint, so a new one is covered without a test of its own.

**Reading the log (E-05, built; the loop chose the details).** `GET /api/v1/audit-events` lists entries newest first, filtered by actor, object, action and time; `GET /api/v1/audit-events/{id}` shows one.

- **Who:** `AUDIT_EVENT:READ` and a role with platform scope. The log covers all brands, so the permission on a brand role would give nothing to somebody who has only brand roles. Only a role of type `PLATFORM` can get it, or any permission whose name starts with `PLATFORM_` (SEC-08): their checks do not ask which role the permission came from, so on a brand role they would open the platform to its holders. Permissions that act on all brands or collectors under another name (every key ending in `_ANY`, `PAYOUT:RUN`, `PACK_SALE:REFUND`, `PACK_MINT:OPERATE`, `PURCHASE_RESTRICTION:MANAGE`, and the still unused `SUPPORT_USER:VIEW`, `COMPLIANCE_AUDIT:VIEW` and `SERVICE_API:INVOKE`) can only be given to a role of type `PLATFORM`, `SUPPORT`, `COMPLIANCE` or `SERVICE` (SEC-11). A new permission like these ends in `_ANY` or is added to the list in `RolePermissionAdminService`. None of all these can be renamed, and nothing can be renamed to one. Only `PLATFORM_ADMIN` has `AUDIT_EVENT:READ`; when compliance staff need it, they get a role of type `PLATFORM`.
- **Personal data:** people are ids, never names. The IP address and browser are left out of the list and shown for one entry at a time.
- **The read is recorded** as `PRIVILEGED_READ` on `AUDIT_EVENT`, with what was looked for, before anything is shown.
- **Paging** follows the last entry seen (`nextCursor`, at most 100 a page), because entries are added while somebody reads.
- **The page (E-11, built)** at `/audit-log` in the admin portal only shows what the API gives: the server filters and pages, and the browser text is shown as text. `GET /api/v1/me` says in `platformWide` whether a role of the user counts for the whole platform, so that the page is offered to exactly those the API lets in; the API decides. The user details link to it (E-12): the page takes ids from its address, and only ids, never a name or an e-mail address.

## Platform continuity requirements

The source treats insolvency/continuity as a first-class requirement (nothing about it was previously captured here). The design implications for the MVP are:

- Keep ownership records exportable and independently verifiable: contract address and token ID must be recoverable without the platform application.
- Plan a **read-only verification survival mode** (ADC lookup, passport viewing, ownership verification, provenance history, metadata export, authenticity proof) that can run while minting, trading, administration, and marketplace functions are off.
- Plan documented **export formats**: collectors (owned ADCs, ownership records, passports, token references, provenance); brands (collections, templates, registry records, issuance history, passport records, audit evidence).
- Keep passport versions immutable once published and registry checkpoints anchored so integrity can be validated off-platform.
- Contractual/operational items (not code): segregated custody, successor-operator framework, brand step-in rights, escrow of source, IaC, schemas, runbooks, and recovery procedures.

### Decision D-10 (2026-12-30): continuity scope for the MVP

**Chosen by the loop: the card's recommended option (B, exports first). The owner can overrule it.**

| Built now | Task |
|---|---|
| Collector export, documented JSON | X-01 |
| Brand export, documented JSON, own brand only | X-02 |
| Read-only verification mode | X-03 |
| Continuity runbook, with database point-in-time recovery and backup copies that cannot be changed | X-04 |
| Public verification without a login | R-03 |

Left to contracts: escrow of source, data and operating material, the successor operator, and brand step-in rights. Not planned: a rehearsed handover to a successor.

| Item | State | Who | Look at it again |
|---|---|---|---|
| TBD-CP-01 custody provider | Parked; sandbox only (D-03) | Owner | Before any public launch |
| TBD-CP-02 escrow provider and release conditions | Parked | Owner and lawyer | Before the first paying brand |
| TBD-CP-03 successor operator | Parked | Owner and lawyer | Before any public launch |
| TBD-CP-04 self-custody migration | Decided (D-14): not offered for now; the draft contract can release one card at a time | Owner | When self-custody is offered |
| TBD-CP-05 long-term metadata storage | Decided: object storage only for the MVP | Owner | When public passport snapshots exist (A-10, R-03): publish them to IPFS or Arweave, without personal data |
| TBD-CP-06 brand step-in rights template | Parked | Owner and lawyer | Before the first paying brand |

## Technology stack alignment

| Area | Source design | Current / MVP direction |
|---|---|---|
| Backend | Java 21, Spring Boot 4.x | Java 27, Spring Boot 4.1 (code is authoritative). |
| Deployment shape | Modular platform; separate Blockchain/Custody and Notification/Audit workers where justified | Modular monolith; same, extracted only when justified. |
| Eventing | Kafka, event sourcing | Transactional outbox in-process first; Kafka (MSK) can sit behind the same event contracts later. |
| Data | Aurora PostgreSQL, Redis, OpenSearch | PostgreSQL only; Redis and OpenSearch deferred until a measured need. |
| Identity | Spring Authorization Server, OAuth2/OIDC, MFA, SSO, passkeys later | Implemented (authorization code + PKCE); real MFA step-up, social/brand SSO, and passkeys pending. |
| Frontends | Next.js collector web, Angular brand/admin, Flutter mobile | Only the Angular admin/brand portal exists; collector web and mobile not started. |
| Media | S3 + CloudFront | `S3MediaStorageAdapter` behind `MediaStoragePort` (AWS SDK v2). Flow: `POST /api/v1/brands/{id}/media-assets/upload-url` returns a presigned PUT ticket (length, content type, SHA-256 and `If-None-Match: *` signed; TTL default 10 min) -> browser PUTs to S3 -> `POST .../media-assets` verifies existence + checksum and stores the canonical `s3://bucket/prefix/key` URI. Viewing: `GET .../media-assets/{id}/content-url` returns a short-lived presigned GET (or the CloudFront URL) for thumbnails, with the same brand-scoped `MEDIA_ASSET:READ` as the list (404 for another brand's asset, 501 when the storage cannot provide one, e.g. the local dev adapter); the portal uses it in `<img src>` without the bearer token. Config: `collectb.media.storage.type=s3` with `collectb.media.storage.s3.{bucket,region,key-prefix,cloudfront-domain,presign-ttl,max-upload-bytes,endpoint-override}`; credentials only via the AWS default provider chain (no credential properties). Prod/production startup requires `type=s3` and a CloudFront domain; `endpoint-override` is development-only. Infra requirements: bucket versioning, app role without `s3:DeleteObject` but with `s3:ListBucket` (else a missing key is a 403), lifecycle rule expiring unregistered uploads, CloudFront OAC with origin path = key prefix, bucket CORS for the portal origin (PUT for uploads; images load without CORS), `nosniff` response header. |
| Blockchain / custody | Polygon ERC-721; Fireblocks (or BitGo); Web3j, Alchemy/Infura | Not started; sandbox adapters first (decision 3). |
| Observability | Prometheus, Grafana, Loki, OpenTelemetry; track issuance rate, transaction failures, wallet operations, brand activity | Not started; define these business metrics alongside P3–P5. |
| Token claims | `user_id`, `actor_type`, roles, permissions, `scope_type`/`scope_id`, authentication strength, correlation ID; short-lived access tokens; no credential or custody data in tokens | Implemented in the JWT customizer (including `actor_type` and a per-token `correlation_id`); tokens must still never carry secrets, and refresh/step-up behavior is not yet exercised beyond Catalog. |
| Design system | Shared tokens (color, type, motion, rarity effects), brand skins, shared API contracts across collector web, mobile, brand and admin portals | Only the admin/brand portal's PrimeNG/AG Grid theme exists; define tokens and contracts when the collector portal starts. |
| Real-time | WebSocket/SSE for live drops, ownership updates, edition availability | Deferred with the collector portal and marketplace. |
| Deployment | EKS or ECS/Fargate; ALB/ingress; cert management; KEDA/Karpenter for drop spikes | Not started; local Docker Compose PostgreSQL only. |

## Module boundaries and deployment

The target is one Maven module per business boundary, assembled into the deployable Platform API. Keep the shared PostgreSQL database for the MVP, but enforce ownership in code: a module writes its own tables and exposes application-level operations to other modules; callers should not reach into another module's repositories or JPA entities.

| Context | Current repository state | Target MVP placement |
|---|---|---|
| Identity | `collectb-identity` module | Keep as a reusable module. |
| Brand and Catalog | Brand implementation lives in `collectb-brand`; collection, template, and media-reference services live in `collectb-catalog`. | Keep Brand and Catalog as separate modules; preserve the Catalog-owned Brand policy port and Platform API adapter. |
| Collector | `collectb-collector` module implemented (P2): profile entity, self read (`GET /api/v1/collectors/me`), admin read (`GET /api/v1/admin/collectors/{id}`, `COLLECTOR_PROFILE:READ_ANY`), and the `CollectorEligibilityPolicy` port. Profile is created at registration via `CollectorRegistrationPort` (adapter in platform-api). | Future ADC issuance consumes `CollectorEligibilityPolicy`; KYC/onboarding flows and status-change endpoints are not built. |
| ADC and Ownership | `collectb-adc` module exists: the `adc`, `edition_serial` and `edition_counter` tables (A-02) and the `Adc` entity with its status guard (A-03). Serial allocation, issuance requests, ownership, registry entries, the pack mint, the digital passport (A-10) and issuing a card directly, without a pack (A-12), are built; the endpoints (A-13) and the portal screen (A-15) for the last are not. | Add a focused ADC/ownership module; keep the related aggregates internally cohesive while exposing separate ownership operations/contracts. |
| Custody and Blockchain | No integration module/service found. | Define adapter boundaries now; initially stub/simulate external operations for development. Deploy separately only when security, reliability, or operational ownership warrants it. |
| Audit, History, Notification | `collectb-audit` holds the audit log, its writer (E-03) and its reader (E-05); Identity, Collector, Brand, Catalog and the Platform API write to it (E-04, E-10). No History or Notification module. | Keep event contracts and persistence ownership distinct. Start with reliable in-process/outbox delivery; separate workers/services when needed. |
| Community | Rooms, messages, reports, blocks and the collector screens, and the moderation API (CM-01 to CM-06), off in production. Moderation screens not built. | `collectb-community` module with no sibling dependencies; its ports are answered by adapters in Platform API (CM-00, [community-chat.md](community-chat.md)). |
| Platform API | `collectb-platform-api` is the Spring Boot application and composes Identity, Brand, and Catalog. | Remains the composition/deployment root for business modules; owns application configuration and shared Liquibase changelog. |
| Admin Portal | `collectb-admin-portal` Angular application | Separate frontend deployment; calls Platform API, not domain databases. |

```mermaid
flowchart LR
    Portal[Brand / Collector Portals] --> API[Platform API]
    API --> Identity[Identity]
    API --> Brand[Brand]
    API --> Catalog[Catalog]
    API --> Collector[Collector]
    API --> ADC[ADC / Ownership]
    ADC --> Custody[Custody adapter]
    ADC --> Chain[Blockchain adapter]
    ADC --> Events[Outbox / domain events]
    Events --> Audit[Audit]
    Events --> History[History read model]
    Events --> Notify[Notification]
    Identity --> DB[(Shared PostgreSQL)]
    Brand --> DB
    Catalog --> DB
    Collector --> DB
    ADC --> DB
```

This is a logical boundary diagram, not a claim that the adapters/workers or all modules already exist. For the MVP, business modules remain in one Platform API deployment. Custody/blockchain and notification/audit processing can become separate deployments when their operational needs justify it; avoid committing to microservice operations before then.

## Main sequence flows

### Create a collection

```mermaid
sequenceDiagram
    actor Editor as Brand editor
    participant Portal as Brand Portal
    participant API as Platform API
    participant Brand as Brand context
    participant Catalog as Catalog context
    participant DB as PostgreSQL
    Editor->>Portal: Create collection for brand
    Portal->>API: Authenticated create request
    API->>Brand: Check brand-scoped permission and active license
    Brand-->>API: Authorized / rejected
    API->>Catalog: Create collection(command)
    Catalog->>Catalog: Validate collection fields and brand reference
    Catalog->>DB: Persist collection in DRAFT
    DB-->>Catalog: Collection id
    Catalog-->>API: Collection created
    API-->>Portal: Collection details
```

The collection belongs to a brand and is a catalog definition, not an owned asset. Template creation/publication follows as a separate Catalog operation: validate edition rules and metadata, attach media references, and enforce the documented template lifecycle before allowing issuance. Media storage can use the document's S3/CloudFront target; until that integration exists, retain a storage abstraction and checksum/reference rather than coupling the domain model to a provider.

### Issue an ADC, assign custody, and register blockchain proof

```mermaid
sequenceDiagram
    actor Editor as Authorized brand user
    participant Portal as Brand Portal
    participant API as Platform API
    participant Brand as Brand context
    participant Catalog as Catalog context
    participant Collector as Collector context
    participant ADC as ADC / Ownership
    participant Custody as Custody adapter
    participant Chain as Blockchain adapter
    participant Contract as ERC-721 contract
    participant DB as PostgreSQL
    Editor->>Portal: Issue template to collector + idempotency key
    Portal->>API: Authenticated issuance command
    API->>Brand: Validate scoped authority and minting rights
    API->>Catalog: Validate published template, edition capacity, metadata
    API->>Collector: Validate active and eligible collector
    API->>ADC: Create issuance(command, idempotency key)
    ADC->>DB: Persist ADC as PENDING_ISSUANCE
    ADC->>DB: Persist initial ownership/passport/registry state
    ADC->>Custody: Resolve or create collector wallet
    Custody-->>ADC: Custodial wallet reference
    ADC->>Chain: Submit mint(ADC, wallet, metadata/passport hash)
    Chain->>Contract: Mint proof token
    Contract-->>Chain: Transaction/event
    Chain-->>ADC: Pending/confirmed result
    Chain->>Chain: Reconcile chain event against issuance
    ADC->>DB: On confirmation, record token/proof and finalize ownership
    ADC->>DB: Append audit/history event and notification outbox event
    ADC-->>API: Pending or issued result
    API-->>Portal: Issuance status
```

The command must be idempotent: a retry with the same key returns the existing issuance rather than creating another ADC/token. A created ADC remains `PENDING_ISSUANCE` until chain confirmation; a definitive failure becomes `ISSUANCE_FAILED` with an explicit retry/cancel path. Provider calls and database updates are not one transaction, so persist intent/outbox state and reconcile independently. Do not report a final issued/verified state solely because a provider submission was accepted.

Additional reliability and security requirements from the source flow:

- **Independent reconciliation.** Blockchain events are monitored independently of the issuing request and reconciled against internal mint records, using `txHash` plus `blockNumber`/`logIndex` so a transaction emitting several events cannot be double-counted.
- **Audit content.** Record who initiated the issuance, which template was used, which ADC was created, which wallet received the token, and the validation results, under one correlation ID.
- **Custody security.** The collector never controls the private key in the MVP; the token is held in the platform-managed custodial wallet, and no response, log, or event may carry key material.
- **Initial passport.** The first immutable passport version (snapshot URI and hash) is created at issuance, and its hash is the `initialPassportVersionHash` submitted with the mint.
- **Notification after confirmation only.** Collector and brand are notified once the issuance is confirmed (via the outbox); a notification failure never reverses a confirmed issuance.

**Built (A-12): direct issuance of one card, without a pack.** On with `collectb.issuance.enabled` (the development profile); off elsewhere, where there is no real custody or chain provider. There is no endpoint or screen yet (A-13, A-15).

- **Parts.** `IssuanceCommandService` (platform-api) checks the caller and, in one transaction, changes the card and writes event and audit entry. `DirectIssuanceService` (collectb-adc) owns the card's steps and the table `issuance_mint`, one row per mint attempt. `IssuanceOrchestrator` runs every 5 seconds and talks to custody and the chain with no transaction open. What a pack mint needs too exists once: `CardProofService`, `CardCancellation`, `CardMintGateway` (A-17).
- **Issue.** Caller (D-06), then the key, then template and collector. The same key gives the same card, even after the template was retired. Then serial, card, metadata token, registry entry, passport, ownership and first attempt are stored together; a refusal leaves nothing, so the key can be used again.
- **Attempt.** `PENDING → SUBMITTING` (stored before the chain is called) `→ SUBMITTED → CONFIRMED` or `FAILED`, or `PENDING → CANCELLED`. Key `adc-mint:{adc}`, then `adc-mint:{adc}:{n}`. The card becomes ISSUED only when confirmed.
- **Failed** is stored only when no token can appear: the chain reported it, or the key is fenced. Reasons: `FAILED_ON_CHAIN`, `REFUSED`, `RECIPIENT_UNAVAILABLE` (the collector became ineligible after the card was prepared), `NOT_SENT` (given up before the chain was reached, by a run that stopped before storing why). An outage, or a collector who is not eligible before that, only delays. An attempt that has not moved for an hour logs `issuance_stuck` once.
- **Retry** is asked for by the brand, never automatic. Same serial and hashes, new key. **Cancel** is possible until the card is on its way, and after a failure; the serial is free again (D-01).
- **Serials.** Direct issue takes the highest free serial, packs the lowest. With one order for both, a skipped number would tell the brand which template a sealed pack drew (PK-04). What remains, because both share one stock: near the end of an edition an issuer can tell from "sold out" that a pack took the template, by counting what is left or by leaving one serial and trying again after a sale. Each such card is in the audit log. So A-13 must show no count of what is left and must limit issues and cancels per brand and template; only serials set aside for direct issue would remove it. An open edition, which the Catalog does not have, has no highest serial and cannot be issued directly.
- **Brand first.** Every command names the brand, and the caller is checked for it before anything is read. Another brand's template or card is "not found", whatever its status.
- **A card from a pack is "not found"** to both, or its brand could learn what a sealed pack holds or take a card out of it (PK-04).
- **Events:** `adc.issuance-requested`, `adc.issued`, `adc.issuance-cancelled` (card, brand, collector, template), `adc.issuance-retried` and `adc.issuance-failed` (card, brand, attempt; the last with the reason). Never for a card from a pack.
- **Accepted by the owner (2027-01-01):** an issue that was accepted is finished even if the brand is suspended afterwards, while new ones and retries are refused; a template that packs use may also be issued directly, although both draw on the same serials. Packs already held keep theirs.

### Verify authenticity, ownership, and provenance

```mermaid
sequenceDiagram
    actor Collector
    participant Portal as Collector Portal
    participant API as Platform API
    participant ADC as ADC / Ownership
    participant Registry as Registry / Blockchain context
    participant Chain as Polygon RPC/indexer
    Collector->>Portal: Open ADC or request verification
    Portal->>API: Read ADC verification view
    API->>ADC: Load ADC, current ownership, passport and history references
    ADC->>Registry: Load registry entry and token reference
    Registry->>Chain: Verify official contract, token existence and current wallet
    Chain-->>Registry: Chain proof / confirmation status
    Registry-->>ADC: Proof verification result
    ADC-->>API: Combined status and provenance view
    API-->>Portal: Authenticity, ownership, provenance and freshness indicators
```

The response should distinguish the platform's off-chain owner/beneficial-owner record from the on-chain wallet proof and indicate pending/stale/unavailable chain data rather than silently treating missing proof as success. Public collector history is role-filtered; operational/security events remain restricted to authorized support, brand, or compliance roles.

### Transfer ownership

```mermaid
sequenceDiagram
    actor Owner as Current owner
    participant Portal as Collector Portal
    participant API as Platform API
    participant ADC as ADC / Ownership
    participant Collector as Collector context
    participant Custody as Custody adapter
    participant Chain as Blockchain adapter
    participant DB as PostgreSQL
    Owner->>Portal: Request transfer to eligible collector
    Portal->>API: Authenticated transfer command + idempotency key
    API->>ADC: Validate current owner, ADC state and transfer policy
    ADC->>Collector: Validate recipient eligibility
    ADC->>DB: Record transfer as pending
    ADC->>Custody: Resolve recipient wallet and authorize movement
    Custody-->>ADC: Destination wallet reference
    ADC->>Chain: Submit token transfer
    Chain-->>ADC: Pending/confirmed/failure result
    ADC->>DB: On confirmation, close prior ownership and create new owner record
    ADC->>DB: Append history/audit and outbox event
    ADC-->>API: Transfer status
    API-->>Portal: Pending or completed transfer
```

The detailed transfer policy is not settled by the source document. The sequence therefore assumes a platform-authorized custodial transfer and leaves self-custody, marketplace settlement, reversals, and legal transfer restrictions for explicit policy design. Make retries idempotent and reconcile ambiguous provider outcomes.

**Changed by the owner (2026-12-27):** between two collectors on the platform, ownership moves in the ledger first and the chain follows, for a single card as for a sealed pack. The diagram's confirm-first order would apply only to a transfer that leaves platform custody, which is not offered (D-14).

### Pack purchase (epic E13)

Primary sale of sealed packs, designed 2026-12-05. It is **not built yet**; the decisions behind it are the PK-01 to PK-06 sections above, and the board epic E13 (cards PK-00 to PK-63) carries the work. It differs from the source design, where primary issuance is brand-initiated and free (`paymentStatus: NOT_REQUIRED`): here a collector pays, and ADCs are created and minted only after the payment is confirmed. Manual single-ADC issuance (the flow above, A-12) stays as it is.

#### Sell a sealed pack

```mermaid
sequenceDiagram
    actor Collector
    participant API as Platform API
    participant Commerce as Commerce (orchestration)
    participant Pack as Pack definitions
    participant Brand as Brand terms
    participant ADC as ADC / serial pool
    participant Pay as PaymentPort (mock first)
    participant Chain as Blockchain adapter
    participant DB as PostgreSQL
    Collector->>API: Checkout pack + idempotency key
    API->>Commerce: Start purchase (collector, pack definition)
    Commerce->>Commerce: Check collector eligibility, age and blocked places (PK-63)
    Commerce->>Pack: Is every slot fillable now? (published, issuable, stock net of holds)
    Commerce->>Brand: Terms at now (hold duration, fee)
    Commerce->>ADC: Hold: reserve exact serials (SKIP LOCKED) and draw hidden contents
    Commerce->>DB: purchase_order HELD with expiry + price snapshot + draw record
    Commerce->>Pay: Authorize (or create payment)
    Pay-->>Commerce: Confirmation (webhook or poll), deduplicated by provider event id
    Commerce->>DB: Order lock, then PAID
    Commerce->>Commerce: Re-check buyer, brand, set and held templates
    Commerce->>Pay: Capture (intent stored first)
    Pay-->>Commerce: Capture confirmed: transaction SETTLED, order PAID
    Commerce->>Pay: Look up the payment (our rows are not proof of money)
    Commerce->>ADC: Fill: create ADCs on the held serials, ownership to buyer, pack SEALED
    Commerce->>DB: order FULFILLED + outbox "purchase confirmed" and "mint requested"
    Commerce-->>API: Purchase status (confirming)
    Note over Commerce,Chain: later, from the outbox
    Commerce->>Chain: One mint batch for the whole pack (placeholder metadata, salted hashes)
    Chain-->>Commerce: Pending, then confirmed per token (txHash, logIndex)
    Commerce->>ADC: ADCs ISSUED when their mint is CONFIRMED (D-02)
```

Rules that hold across the flow:

- **Hold.** The hold reserves exact serials and fixes the hidden contents, so what was checked is what is delivered and a paid pack can always be filled. Expiry (brand terms, default 10 minutes) or a failed payment releases the serials and voids or cancels the payment. A confirmation arriving after expiry is refunded or flagged, never filled from released serials (PK-36).
- **Idempotency and races.** Checkout is idempotent by key. Payment confirmation and expiry race on the order row: take a row lock and check the state before acting. One confirmed payment fills exactly one pack.
- **Provider calls.** Persist the intent before every payment or chain call, treat the provider result as pending until confirmed, and drive retries and reconciliation from stored state and the outbox (PK-36, PK-34).
- **Money.** Integer minor units with currency. The price is snapshotted on the order. The platform is the seller of record and stored on the transaction (PK-06); gross, fee and net follow the brand terms in force at the sale (PK-02).
- **Sealed.** While `SEALED`, no API, event, log, export or audit view shows the contents; only the audited break-glass role may read the draw record (PK-04).

#### Open, transfer and refund

- **Open (owner only, idempotent).** Reveals the real metadata and the per-ADC salts once, then freezes the metadata (PK-04). Pack `SEALED` → `OPENED`. Recommended: opening requires the mint batch to be confirmed, because the reveal acts on minted tokens; until then the vault shows the pack as "confirming".
- **Transfer a sealed pack.** An eligible collector, one atomic ownership change for all ADCs, the chain transfers as one batch (PK-04, PK-33). See the open point below about ownership and chain confirmation.
- **Refund (safeguard).** Only a `SEALED` pack still owned by the original buyer. Order: lock and void in the ledger, refund the payment, burn the tokens asynchronously (PK-05, PK-35).

#### State machines

| Object | Allowed transitions | Triggered by |
|---|---|---|
| Pack definition | `DRAFT → READY_FOR_REVIEW → APPROVED → PUBLISHED → RETIRED` (+ `CHANGES_REQUESTED`; `READY_FOR_REVIEW` or `APPROVED → DRAFT` by withdrawal) | Same independent-review and MFA rules as templates; published content immutable (PK-11) |
| Purchase order (hold) | (new) → `HELD` | Checkout command |
| | `HELD → PAYMENT_PENDING → PAID → FULFILLED` | Payment submission, confirmed payment, pack filled |
| | `HELD` / `PAYMENT_PENDING → EXPIRED` | Hold timeout (serials released) |
| | `HELD` / `PAYMENT_PENDING → FAILED` / `CANCELLED` | Payment failure, collector cancel (serials released) |
| | `FULFILLED → REFUND_PENDING → REFUNDED` | Refund safeguard (PK-35) |
| Payment attempt | `CREATED → AUTHORIZED → CAPTURED`; `→ VOIDED` / `FAILED` / `REFUNDED` | `PaymentPort` events; authorize/capture only if the provider supports it |
| Pack instance (ADC module) | `HELD → SEALED → OPENED`; `HELD → RELEASED`; `SEALED → VOIDED` | Hold, fill, owner open, hold expiry, refund |
| Edition serial | `FREE → RESERVED` (hold) `→ CONFIRMED` (ADC `ISSUED`); `RESERVED → FREE` (hold released) | D-01 pool; a refunded serial after the mint was submitted becomes `RETIRED` (PK-05) |
| Mint batch | `PENDING → SUBMITTED → CONFIRMED` / `FAILED`; `FAILED → SUBMITTED` (retry the whole batch) | Outbox, then blockchain reconciliation; each ADC's own `mint_status` follows (D-02) |
| Brand payout accrual | `ACCRUED → AVAILABLE` (after the reserve period) `→ PAID`; `→ REVERSED` on refund | Commerce, payout run (mock until PK-61) |

#### Points to settle (found while writing this section)

1. **Ownership versus chain confirmation on a sealed-pack transfer. Settled by the owner (2026-12-06).** PK-04 chose one atomic ledger change with the chain transfers pending, which conflicts with the transfer flow above ("never change current ownership before authoritative confirmation"). Decision: **ledger first, chain follows.** With platform custodial wallets the ledger is the authority and the chain only proof (D-05 option A), so ownership of a sealed pack moves at once and the platform shows the pack as "confirming" until the batch transfer is confirmed. A failed or ambiguous chain transfer is retried and reconciled; it never rolls ownership back silently. A sealed pack can be transferred **only after it is minted** (owner decision 2026-12-17, PK-34f; it replaces the original rule that allowed a transfer while the mint batch was pending). This applies to sealed-pack transfer (PK-33); since 2026-12-27 the same rule covers a single card sent to another collector (D-05).
2. **Hold reserves serials before the ADC rows exist.** D-01 reserves a serial in the transaction that creates the ADC. A hold reserves it earlier, so `edition_serial` needs a reference to the holder (hold or pack) and the ADC rows are created on the held serials at fill. Schema impact on the ADC module (A-02 changelog, A-04 service). **Done in PK-21:** `edition_serial.pack_id`; filling still has to create the ADCs on those serials.
3. **`RETIRED` serial status. Settled by the owner (2026-12-06).** PK-05 retires refunded serials, so the `edition_serial` status CHECK needs `RETIRED`. Decision: a serial is **retired once its mint was submitted** (a token may exist on-chain); a refund **before** submission is an ordinary D-01 cancellation and returns the serial to the pool. Schema change for the ADC module (A-02 changelog, A-04 service).
4. **ADC states during the sale.** Until the mint batch is confirmed the ADCs stay `PENDING_ISSUANCE` (D-02: `ISSUED` only on a confirmed mint), though the buyer already owns the sealed pack. A refund while the mint is `SUBMITTED` must wait for confirmation or failure, because D-02 allows cancelling only when the mint is `NOT_SUBMITTED` or `FAILED`; after `ISSUED` the voided ADC uses `asset_status` `BURNED` (PK-05).
5. **Mint batch versus per-ADC records.** One batch row, with each ADC keeping its own `mint_status` (D-02); the batch status is derived. PK-34 must also generalize B-04's per-ADC mint intent.

Source design (platform-design-and-tech-stack.md) mismatches to record in Appendix C style: its `Transaction` type `PRIMARY_ISSUANCE` and `SettlementRecord` `NOT_REQUIRED` example describe a free brand-initiated issuance; the Trading Service that coordinates purchase and settlement is here the primary-sale part of `collectb-commerce` (PK-03); packs, holds, sealed packs and brand commercial terms do not appear in the source at all.

## Decisions to close before database/API implementation

1. Define edition reservation and serial-number allocation under concurrent issuance, including cancellation/retry behavior. *Decided 2026-12-04 (D-01): see the decision table above.*
2. Confirm ADC, ownership, passport, registry, token, custody, freeze, recovery, and transfer state transitions and their authoritative source. *Decided 2026-12-04 (D-02): see the transition table above.*
3. Decide whether the initial MVP uses a real custody/blockchain provider or a sandbox adapter, and define reconciliation/finality requirements. *Decided 2026-12-12 (D-03): sandbox adapters; see the decision table above.*
4. Define what is anchored on-chain (at minimum a stable proof/reference or hash) and how passport/registry versions map to those anchors. *Source default:* immutable issuance proof (`issuanceHash`, `initialPassportVersionHash`) at mint; later passport versions anchored through registry checkpoints/root hashes (see "Blockchain anchoring and Digital Passport model"). *Decided 2026-12-12 (D-04): see the decision table above.*
5. Decide the initial custody-account-to-wallet cardinality and whether transfers are restricted to platform custodial wallets. *Source default:* a collector has at least one platform-managed wallet (`1→1..*`), possibly several later by chain, provider, or custody model. *Decided 2026-12-12 (D-05): see the decision table above.*
6. Define role/permission checks for collection/template create, review, publish, and ADC issuance; preserve the rule that scope is separate from permission resource/action.
7. Define event/outbox retention, audit/history visibility, and notification delivery guarantees. *Decided 2026-12-12 (D-07): see the decision tables above.*
8. Define the module approach for Collector and future contexts, keeping module ownership explicit while sharing the MVP database.
9. Define who may issue ADCs: the source's `BRAND_EDITOR` and `PLATFORM_ADMIN` both exclude issuance and no `BRAND_ADMIN`/issuer permission set is specified. Decide the role, its `adc:*` permissions, step-up requirement, and whether issuance needs a second approver. **Answered: see Decision D-06.**
10. Decide whether the Brand Application workflow (`BrandApplication` entity, review states, evidence, decision history) is in the MVP or whether Platform Admins keep creating Brands directly, and how `licenseStatus` ties to Brand lifecycle states. *Decided 2026-12-30 (D-08): deferred; Platform Admins create brands.*
11. Settle one ADC state machine (source lifecycle vs. issuance-flow states) and align collection review/pause states with the template lifecycle. *Decided 2026-12-04 (D-02): three orthogonal fields with the `PENDING_ISSUANCE` / `ISSUANCE_FAILED` vocabulary; Collection keeps the implemented set without `PAUSED` (working default).*
12. Decide which continuity commitments become MVP engineering work (export formats, read-only verification mode) versus contractual/operational items (escrow, step-in rights, successor operator), and resolve TBD-CP-01..06. *Decided 2026-12-30 (D-10): exports first; see the decision tables above.*
13. Decide the audit event set and persistence for identity milestone acceptance (login, failed login, token issuance, role/permission changes, privileged access, access denial) before the Audit module is built. *Decided 2026-12-30 (D-11): see the decision tables above.*

## Prioritized MVP implementation backlog

| Priority | Work item | Dependencies | Exit criteria |
|---|---|---|---|
| P0 | Close the design decisions above that affect state, ownership, custody, and chain consistency. | This design review | Approved lifecycle/state transitions, issuance retry semantics, custody/chain sandbox-vs-provider approach, and ownership/passport proof rules. |
| P1 | Complete and verify the Brand/Catalog vertical slice in `collectb-catalog`: collection operations, media metadata/reference handling, template metadata and edition rules, and draft/review/publish lifecycle. | Brand module; existing Liquibase tables; P0 permission/lifecycle decisions | Authorized brand users can create and manage collections/templates; only a published template in a published collection is eligible for issuance. Object-storage upload (S3/CloudFront adapter, presigned tickets, portal upload UI) and the `IssuabilityPolicy` port are built; real MFA step-up remains. |
| P2 (done) | Implement the Collector module over the existing `collector` table, including profile retrieval and explicit active/eligibility validation. | Identity; P0 collector eligibility rules | Collector API/service distinguishes an existing account from one eligible to receive an ADC; tests cover ineligible/suspended cases. |
| P3 | Add the ADC/Ownership module and off-chain issuance records: unique ADC identity/serial, issuance idempotency, ownership history, Digital Passport with immutable versions, and Registry Entry. | P1 published templates; P2 eligible collectors; P0 serial/state rules | Repeated issuance commands with the same idempotency key do not create duplicate ADCs; pending/failure/success transitions and passport versioning are tested without an external provider. |
| P4 | Add a custody port and development/sandbox adapter for collector-to-wallet resolution, account mapping, freeze/recovery hooks, and auditable outcomes. | P2; P3; P0 custody policy | Issuance can resolve a non-secret wallet/provider reference; provider failure is recoverable and never leaks key material. |
| P5 | Add the Blockchain adapter and proof-registration/reconciliation flow against the chosen sandbox or test network; define the ERC-721 interface and the minimal on-chain reference/hash. | P3; P4; P0 finality/anchor decisions | Issuance remains pending until verified confirmation; duplicate/replayed events are safe; failure and reconciliation behavior are tested. |
| P6 | Deliver collector Vault and verification read APIs that combine ADC, beneficial ownership, passport/registry, and chain-proof status. | P3; P5 | Collector can view an ADC and receive distinct authentic/ownership/provenance and pending/stale/unavailable proof indicators; access control is tested. |
| P7 | Add minimum audit/history event capture and notification after confirmed business outcomes; build timeline reads from authoritative records/events. | P3–P6; P0 visibility and event-delivery decisions | Critical issuance/assignment/transfer actions are auditable; timeline visibility is role-filtered; failed notification delivery does not undo a confirmed issuance. |
| P8 (proposed) | Continuity foundations: documented export formats for collectors and brands, and a read-only verification mode (ADC lookup, passport view, ownership/provenance, proof validation). | P3, P5, P6; decision 12 | Exports reproduce ownership, passport, token references, and provenance; verification endpoints work with commercial functions disabled. Source requirement, not yet scheduled. |
| Deferred | Brand Application workflow (D-08), marketplace, auctions, complex trading, AI recommendations, multi-chain, advanced fraud detection. | Core MVP proven | Do not start until issuance, custody, ownership, verification, and registry flows meet agreed acceptance criteria. |

Implement each priority as a tested vertical slice and preserve the module ownership rules above. The Catalog implementation slice is now in place; finish its remaining integration and test gaps before beginning ADC issuance. P2 (Collector) is done, so P3 (ADC/Ownership off-chain issuance) is the next product slice once the P0 decisions it depends on are closed; issuance requires both a validated published template and an eligible Collector contract.

## MVP capability traceability

The source's MVP functional capabilities mapped to the backlog, so progress against the original scope is visible.

| MVP capability (source) | Backlog item | Status |
|---|---|---|
| Brand creates a collection | P1 | Built (draft → publish lifecycle, brand-scoped, MFA outside development). |
| Brand uploads collectible metadata and artwork; media stored in S3, delivered through CloudFront | P1 | Metadata and media references, object verification, presigned upload tickets, the S3/CloudFront adapter (CAT-06) and the portal upload UI with a media library (CAT-07, CAT-10) built. |
| Templates and ADCs stored in PostgreSQL | P1, P3 | Templates built; ADCs not built. |
| Blockchain Service registers the ADC's proof on Polygon | P5 | Not started. |
| Custody Service assigns the asset to a collector account using Fireblocks | P4 | Not started. |
| Collector views the collectible in the portal or mobile app | P6 | Not started (no collector portal or mobile app). |
| Collector verifies authenticity, ownership, and provenance | P6 | Not started. |
| Audit, history, and notification around confirmed outcomes | P7 | The audit log records identity events (E-03, E-04) and brand and template decisions (E-10). History and notification not started. |
| Continuity and portability commitments | P8 (proposed) | Not scheduled. |

## Current implementation gaps

- Catalog now provides Brand-scoped collection, collectible-template, and media-reference APIs, with draft/edit, review submission/withdrawal, independent review, approval, publication, retirement, and template cloning operations. Collection publication requires at least one published template. The Catalog `IssuabilityPolicy` port (CAT-08) tells a future issuer whether a template is issuable and how many editions remain; it is not yet consumed (A-06 does that). Approval, publishing, and retirement require MFA strength (`mfa` or `mfa_pwd`) except for the temporary development-only bypass described below.
- The Brand Portal now exposes collection/template management, review actions, traits editing, and media upload and library (tabbed catalog page, CAT-10). Playwright end-to-end tests (QA-01, `npm run e2e`) cover sign-in, the catalog and the create-to-publish workflow against the running stack. Integration tests exercise the main create-to-publish path, reject ordinary-password review, reject collection publication before a template is published, and reject cross-brand access.
- Media: `MediaStoragePort` (catalog) has a development-only local filesystem adapter and an S3/CloudFront adapter (CAT-06; `collectb.media.storage.type=s3`, required under prod/production). Brand users request a presigned PUT ticket (`.../media-assets/upload-url`), upload straight to storage, then register the asset; registration verifies object existence, size, content type and SHA-256/SHA-512 (external references are rejected; no adapter fails closed with 503; the dev adapter answers 501 for tickets). A brand-scoped `content-url` endpoint serves viewing URLs. The portal upload UI (CAT-07) and media library (CAT-10) are built. Open items: `cdnUri` is still client-supplied, bucket CORS for the portal origin is untested, there is no media delete, and real-AWS behaviour is only checked against LocalStack/MinIO. Existing identity login tokens provide password strength only; real MFA step-up is not yet implemented.
- Temporary development MFA bypass: `spring-boot:run` names the profile `development` unless `SPRING_PROFILES_ACTIVE` is set, whose profile configuration sets `collectb.catalog.allow-development-mfa-bypass=true`. The backend exposes `catalogMfaRequired` via `/api/v1/me` so the portal uses the same policy and displays a persistent "MFA is mandatory for Production" warning. Permission, Brand scope, state, and independent-review checks remain enforced. Other profiles enforce MFA by default; enabling the bypass outside development or together with `prod`/`production` causes startup failure. Production deployment must explicitly activate its production profile (for example `SPRING_PROFILES_ACTIVE=production`); without a named profile the API does not start (SEC-15). Set the bypass property to `false` to restore strict enforcement in development.
- Collector: P2 slice is in place (profile reads, `CollectorEligibilityPolicy`, admin status changes). Gaps: no KYC/onboarding endpoints. COL-02 added admin `POST /api/v1/admin/collectors/{id}/suspend|reinstate|close` (required reason; `COLLECTOR_PROFILE:SUSPEND_ANY` for suspend/reinstate, `COLLECTOR_PROFILE:CLOSE_ANY` for close; PLATFORM_ADMIN only) and `GET .../status-history` (`READ_ANY`). Transitions: suspend ACTIVE->SUSPENDED, reinstate SUSPENDED->ACTIVE, close from ACTIVE/SUSPENDED/UNDER_REVIEW; CLOSED is final and UNDER_REVIEW is not entered by these endpoints and can be left only by close; illegal transitions are 409. `collector.suspension_source` (IDENTITY/ADMIN) makes an admin hold survive an Identity reactivation, an Identity-sourced suspension cannot be reinstated by an admin, and a reinstate needs the Identity user to be ACTIVE (`CollectorIdentityStatusPort`). Admin actions do not change the Identity user, so a closed collector can still log in. Every status change, including sync changes, is appended to `collector_status_change`, which stays with the Collector module because it holds the written reason, and the audit log stores no free text (D-11); `collector.account_status` follows Identity `account_status` when an admin changes it (COL-01: `CollectorAccountStatusPort`, ACTIVE->ACTIVE, DELETED->CLOSED, others->SUSPENDED; reactivation never lifts UNDER_REVIEW or CLOSED), but the sync fires only on a status change, so issuance should still re-check inside its own transaction. P3 must treat the eligibility result as point-in-time and re-check inside its own issuance transaction; `NotFound` is distinct from `Ineligible`. Users granted the COLLECTOR role after registration get a profile in the same transaction as the grant (COL-03: `CollectorRegistrationPort.onCollectorRoleGranted`, idempotent, an existing profile is kept, and the user's current account status is re-applied so a suspended user gets a suspended profile); users who already held the role before COL-03 and have no profile are not backfilled.
- ADC, ownership, registry, digital passport, sandbox custody and sandbox blockchain are built. Direct issuance without a pack is built as a service and a job (A-12), with no endpoint or screen yet (A-13, A-15). Passport checkpoints (B-09) and real providers are not built.
- Identity, Brand, Catalog, Collector, ADC and Platform API are separate Maven modules; so are Custody and Blockchain; History and Notification remain future modules.
- The verification and transfer sequences above are design artifacts, not implemented flows. Of the issuance sequence, "Built (A-12)" says what exists.
- Not yet built but required by the source: Brand Application workflow and `BRAND_APPLICATION:*` permissions; separation-of-duties platform roles and break-glass role; step-up/MFA beyond Catalog; persisted identity audit events; continuity exports and read-only verification mode; observability and business metrics.

## Implemented behavior notes (Identity and Users)

Behavior of the already-built user-administration screens and APIs, kept here so the domain-ownership section stays about the target design:

- The Users detail API allows authenticated self-view and platform identity administrator access to all of that user's active assignments and derived permissions. When a Brand Admin views another user, the user must have an active assignment in a managed Brand, and both assignments and derived permissions are limited to managed Brand scopes. Identity editing and the global role catalog remain restricted to `PLATFORM_IDENTITY:MANAGE`; Brand Admin grant/revoke controls use the existing Brand-scoped endpoints and assignable-role catalog.
- The Users list returns one row per visible user for both platform identity administrators and Brand Admins, regardless of the number of roles or Brands. The Roles column summarizes visible assignments with their Brand names; individual assignments and revocation controls are available in Details. Brand Admin summaries never include assignments outside their managed Brands.
- Both Brand detail screens also group the Users with access grid by user ID, summarizing roles while retaining per-role revoke actions. Their underlying Brand-scoped APIs continue returning individual assignments so mutations retain precise scope and assignment identity.

## Implemented behavior notes (public catalog, R-13)

- Anonymous reads live under `/api/v1/catalog/**` and are composed in Platform API: Catalog (`PublishedCatalogService`) returns only published, released content; Brand (`ActiveBrandDirectory`) returns only active brands. Do not add non-public reads under this prefix: every GET there is open.
- Artwork is reachable only through a visible template; no route accepts a media asset id or object key.
- Search and filters are applied after the visibility rules, never instead of them: `q` on brands (own or released collection name) and on a brand's collections; `q`, `rarity` and `sort` on a collection's templates; `GET .../collections/{id}/rarities` names only rarities of published templates. Text is at most 100 characters.
- Before public launch: signed CloudFront URLs (delivery URLs are currently permanent there), a rate limit at the edge, and a decision on whether uploaded file names may appear in delivery URLs.

## Implemented behavior notes (public packs, PK-53)

- `GET /api/v1/catalog/packs` is anonymous, like the public catalog: packs that can be filled now, with brand, set, price, card count and odds per slot. No template ids and no stock. At most 50, kept for 30 seconds (`collectb.catalog.public-packs-cache`) because working it out reads every frozen template. The collector portal shows it at `/packs`; there is no buying yet, and PK-50 still adds the signed-in checkout API. Before public launch: a refresh checks every published pack, sold-out ones included, when fewer than 50 are on sale, so stock and publication need aggregate queries.

## Implemented behavior notes (payments, PK-30)

- One payment attempt per transaction, written before the provider is called. State changes only through verified provider events, deduplicated on (provider, event id) in the same database transaction as the change.
- A refund shows on the settlement record (`REFUNDED`); the transaction stays `SETTLED`. Gross is the price without tax, the fee is the brand's rate rounded down.
- Obligations for later tasks: PK-31 derives brand, terms, price and fee on the server (the fill runs after the event's transaction, see purchase notes); PK-36 reconciles `CONFLICT` events; PK-41 pays out nothing for a transaction with an unresolved one.

## Implemented behavior notes (purchase, PK-31)

`PurchaseService` (commerce, internal, no HTTP until PK-50) takes a held pack to the buyer's ADCs. Decisions taken by Claude on 2026-12-13 from the architect's recommendations, open to the owner's change:

- **Capture before fill.** A failed capture then leaves nothing to take back (there is no ADC void until PK-35). PK-61's provider must support authorize and capture.
- **Paid is owed.** After capture nothing is re-checked: a brand suspended or template retired meanwhile does not stop the fill.
- **No sale before release.** A pack of a set whose `releaseStartAt` is in the future is not offerable (it can still be defined and published). `releaseEndAt` stays ignored, as in the public catalog.
- **Paid but unfillable** stays `PAID` with its serials reserved, raises an `ALERT` log line; a permanently unfillable one is then refunded (PK-36).

| From | To | When |
|---|---|---|
| `HELD` | `PAYMENT_PENDING` | `pay`: re-check, sale and attempt stored, then authorize |
| `PAYMENT_PENDING` | `capture_requested_at` set | authorized, not expired, re-check passes; then capture |
| `PAYMENT_PENDING` | `FAILED` | re-check fails before capture (void), or the provider says failed or voided |
| `HELD`, `PAYMENT_PENDING` | `EXPIRED`, `CANCELLED` | only while capture was not requested; an authorization is voided |
| `HELD`, `PAYMENT_PENDING` | `PAID` | attempt captured and transaction settled |
| `PAID` | `FULFILLED` | provider confirms order id and amount, then fill and two outbox rows in one transaction |

- **Work after a crash.** The provider event commits first (`PAID` is the durable work item); `PurchaseRecoveryJob` (30 s) finishes unfilled paid orders and authorized-but-not-captured or not-voided ones. Provider calls repeat with the same idempotency key. A capture or void with no report is looked up at the provider and its final answer applied like a report. A fill that fails for a passing reason is retried without limit (alert from 5 tries); only a failure retrying cannot cure blocks the order. Recovery takes orders least recently tried first.
- **Lock order:** order, payment attempt, transaction, pack, serials.
- **Sealed.** `pack_adc` (write-once) links ADCs to pack cards; the vault hides them until the pack is `OPENED`. Outbox payloads name the order, pack, brand and definition only. ADCs are created `PENDING_ISSUANCE`; registry entry, passport, wallet and issuance confirmation are PK-34's.
- **Open (PK-32, built).** `GET /api/v1/collectors/me/packs` lists the sealed packs the collector holds (name, brand, card count, whether it can be opened) and `POST .../{packId}/open` opens one. The holder is whoever owns all its ADCs; the sale must be `FULFILLED` and its payment not refunded at the provider (a refund does not move the order); the draw seal is checked and compared with the ADCs; the collector who opened it gets the same cards on a repeat. Following the recommendation above, every ADC must be `ISSUED`, so **no pack can be opened until PK-34's mint confirms**. Who and when are kept on `pack`; the `pack.opened` event names the pack only. Per-ADC reveal salts and the on-chain metadata reveal come with PK-34 and A-10. PK-33 and PK-35 must lock the pack row before moving or voiding it.
- **Transfer (PK-33, built).** `POST /api/v1/collectors/me/packs/{packId}/transfer` with an `Idempotency-Key` and `{recipientCollectorId}`. A repeat answers from `pack_transfer` before any other check; then, in order: the sender holds the pack, the sale is `FULFILLED` and not refunded, under the order and pack locks every card is sealed, the sender's and free to move, and only then is the recipient checked (unknown and ineligible get one answer), so a pack that cannot move says nothing about another collector. Ledger first: `pack_transfer` is write-once except `chain_status`, numbered per pack (`sequence_no`). The pack list shows `transferConfirming` until the chain confirms, so until PK-34 it stays true after any transfer. The ledger refuses to move or close one card of a sealed pack. Chosen by the loop, for the owner to confirm: the recipient is named by collector id, there is no acceptance step, and no step-up (collector MFA is not built).
- **Obligations from PK-33.** PK-34 submits a pack's transfers in `sequence_no` order, never skips a failed one, keeps submissions and tx hashes in the Blockchain context and only reports `chain_status` back through an ADC service. PK-35 must refuse a refund of a pack with any `pack_transfer` row, even if it came back to the buyer (PK-05). The ledger guard also covers `VOIDED` packs, so voiding needs its own whole-pack path.
- **Refund (PK-35, built).** `POST /api/v1/admin/packs/{packId}/refund` with a reason: `PACK_SALE:REFUND` (platform administrator only) and MFA. One transaction locks the order, attempt, pack and ADCs, voids the pack (`SEALED` → `VOIDED`, never transferred, wholly the buyer's, no card frozen or with a mint in flight), writes `pack_refund` (the audit record) and moves the order to `REFUND_PENDING`; then the provider is asked, and its `REFUNDED` report (or lookup) makes it `REFUNDED`. Money the provider already returned goes straight there. ADC edges: never submitted → `CANCELLED`, serial `FREE`; mint `FAILED` → `CANCELLED`, serial `RETIRED`; `ISSUED` → `BURNED`, serial `RETIRED`; ownership `REVOKED`, registry entry `REVOKED`.
- **Obligations from PK-35.** PK-34 locks the pack, then its ADCs, and rechecks `VOIDED` before submitting a mint; it ignores `pack.mint-requested` for a voided pack and burns the tokens of every `pack_void` in `PENDING`. A mint may be marked `FAILED` only when no token can still appear, since a refund of `FAILED` cards asks for no burn.
- **Reconciliation (PK-36, built).** `PaymentReconciliationJob` (every 5 minutes, 8 days back) lists the provider's records and applies a final answer a report never brought, through the same path as a report. No sale, or a second reference for one attempt: `ALERT orphan-payment`, never touched. Another order id, amount or currency, or a state that cannot be applied: `ALERT payment-mismatch`. Money captured for a released hold is refunded (order unchanged); a paid order that can never be filled (pack not held or serials not reserved, never a failed integrity check, which waits for a person) releases its serials and goes `PAID` → `REFUND_PENDING` → `REFUNDED`; a capture learned after the hold ran out, with none ever requested, expires the hold instead. A provider refund of a `FULFILLED` sale is recorded and flagged, and the cards are taken back only by the PK-35 refund; it is counted as unresolved on every run until then. Every refund the platform itself decides on is recorded once in `system_refund`.
- **Obligations from PK-36.** PK-41 pays out only `FULFILLED` orders whose money is still `CAPTURED`. PK-61 must list payments by last change, carry our attempt id on each, and page rather than list the whole window every run. Alerts are log lines only: nothing pages anyone.
- **Collector pack API (PK-50, built).** `POST /api/v1/collectors/me/orders` (hold; `Idempotency-Key`), `POST .../{orderId}/pay`, `GET .../{orderId}`, `POST .../{orderId}/cancel`, `GET .../packs/opened`; offers are `GET /api/v1/catalog/packs`. The buyer is the token's collector; errors are fixed texts. No checkout without a payment provider. Limit: 20 checkout/pay requests per account per minute, held in process (development shortcut; per-pack and distributed limits are PK-62). With `collectb.commerce.payment.mock.auto-deliver` (development profile) the mock's events are handed to `PurchaseService`; mock state is in memory, so orders in flight across a restart do not complete. **Opening needs issued cards, so it cannot be run in the app before PK-34.** Age and country checks (PK-63) are still missing.
- **Collector pack screens (PK-51, built).** `/packs` (Buy), `/checkout?order=` (countdown, pay, cancel, polled every 2 s; also where a provider redirect would return) and `/profile/packs` (sealed, opened, reveal). The order id in the URL is the only client state. No transfer screen yet. Purchase end to end is covered at the API (`MockPaymentDeliveryIT`) and the screens by component tests; open needs PK-34.
- **Pack rules and their tests (PK-52).** Publish with independent review: `PackLifecycleIT`. Offered only if every slot can be filled: `PackOfferabilityIT`. Hold with expiry, per-brand duration, last-pack race, repeated key: `CheckoutHoldIT`. Duplicate and out-of-order payment confirmation: `PaymentFlowIT`. Failed payment creates nothing, crash between payment and fill, mint requested only after payment: `PurchaseFlowIT`. No template twice in a pack, expiry creates nothing, no response shows a sealed pack's contents: `PackInvariantIT`. Sealed until opened, only the holder opens: `PackOpenIT`. Sealed transfer: `PackTransferIT`. Refund only sealed and still the buyer's; serials of a submitted mint are retired, others return to the pool: `PackRefundIT`. Missed or unmatched payments: `PaymentReconciliationIT`. Brand isolation: `PackApiIT`, `PayoutLedgerIT`. **Not covered: one mint batch per pack and batch failure and retry, which do not exist before PK-34.**
- **Collector birth date and place (R-17, built; the loop chose the options).** PK-63's age and location checks need data the profile lacked. The collector profile now holds `birth_date`, `age_confirmed_at`, `country` (ISO alpha-2) and `region` (US state, DC or territory code, only with country US), set through `PUT /api/v1/collectors/me/profile` (`COLLECTOR_PROFILE:WRITE`, no id parameter). A birth date rather than a yes/no, so the age is computed at each purchase. It is set once and then locked (a different one gives 409), because a changeable birth date defeats the check; there is no admin correction path yet. The place can move, but only on an ACTIVE account. The values are self-declared and unverified. The collector sees their birth date; admin reads and status-change responses omit it and show only whether and when the age was confirmed, and the place. Only the collector id is logged.
- **Purchase limits and screening (PK-62, built; the loop took the card's suggestion).** A pack definition may carry `max_per_collector` (1 to 10000, part of the draft only, cleared when an update leaves it out); without one the platform default `collectb.commerce.purchase.max-per-collector` (10) applies. `CheckoutHoldService.hold` counts the buyer's orders for that pack in HELD, PAYMENT_PENDING, PAID, FULFILLED and REFUND_PENDING, under the per-buyer lock that already serialises their checkouts, so parallel requests cannot pass the limit; a released or refunded order gives the allowance back. Over the limit answers 409. Checkout rate limiting (429) is PK-50's `PurchaseRateLimiter`. `PaymentScreeningPort` is where a provider's fraud result will decide a sale after authorization: a refusal takes the same path as a no-longer-sellable pack (authorization voided, order failed). No adapter exists yet, so nothing is screened until PK-61.
- **Age and place at checkout (PK-63, built; the loop chose the options).** `CheckoutBuyerPolicyAdapter.requireEligible` (so at checkout and again before payment) also asks `PurchaseRestrictionService`: the collector must have a confirmed birth date (R-17) that makes them at least `collectb.commerce.purchase.min-age` (default 18; counsel to confirm, some states differ), and a country, and neither the country nor, for the US, the state may be on the block list. Location is the collector's declared profile place, the only place data the platform has before real billing details exist; it is self-declared, so it is a gate against honest mistakes and casual attempts, not proof, and PK-61 should add the provider's billing country. The block list is `purchase_block_rule` (country, or country plus US state; removing keeps the row), read and edited only with `PURCHASE_RESTRICTION:MANAGE` (platform admin; changes need MFA step-up), through `/api/v1/admin/purchase-restrictions`. It starts empty: which places to block is a legal decision for counsel (PK-06), and it must be filled before real money is accepted. Each refusal is written to `checkout_refusal` in its own transaction (reason, country, state), so it stays although the checkout rolls back. Refusals answer 403 with a fixed sentence per reason; the portal links to the profile when the fix is there.
- **Payout ledger (PK-41, built).** A fill accrues the sale's net (`settlement_record`, fee rounded down) as `PAYABLE` and `RESERVE` entries (reserve = net × `reserve_bps`, rounded up, due after `reserve_days`, both from the sale's own terms). Every recorded refund adds the negative mirror. An entry is paid when due and its order is `FULFILLED`, attempt `CAPTURED` and no conflicting provider event, or when the sale was reversed (the pair nets to nothing, or takes back what was paid). The run is manual, per brand and one currency at a time: the contract's payout currency unless the admin names another (so earlier sales in a different currency are not stranded); its minimum applies only to the payout currency; only with the mock provider. **Exception to PK-04 (chosen by the loop):** the ledger lists one row per sale (amounts, template-pool pack definition, sale day, status), with dates cut to the day, because a brand has to check what it is owed; it names no buyer, order or pack.
- **Gaps after PK-41.** A conflicting event holds a sale for ever (no resolution workflow); a mismatch only reconciliation sees is not stored; chargebacks have no event of their own, so PK-61 must not report them as refunds; a refund after a payout with no later sales is never recovered.
- **Logs.** Failed writes are logged by exception class only and the datasource sets `logServerErrorDetail=false`, so a database error cannot name a held template or serial. A refund seen inside the fill transaction stops the fill.
- **Left for later:** PK-41 pays out only `FULFILLED` orders whose money is still `CAPTURED`; PK-50 (buyer from the token, rate limit, something that delivers mock events in the running app), PK-34 (consume `pack.mint-requested`). Of the PK-23 obligations, protecting `pack_template` and odds, limiting reads of the draw tables, the non-owner database role and real alerting are still open.

### Brand portal sign-in (SEC-01)

The portals share one sign-in session on the authorization server but not tokens. Client `collectb-web` (brand and admin portal) is issued only to accounts holding at least one role that is not a collector role; the rule is enforced on authorize and on every token request.
Tokens are not bound to a client: a collector token is still accepted by the API on its own permissions, so brand data is protected by the method-level permission and brand-scope checks, not by this rule.
