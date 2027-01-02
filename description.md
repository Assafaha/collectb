# Project Activity Log

## 2026-08-30 17:42 (+03:00)
- Added `docker-compose.yml` to run PostgreSQL in a container named `collectb`.
- Configured credentials and database:
  - `POSTGRES_USER=collectdb`
  - `POSTGRES_PASSWORD=abc123`
  - `POSTGRES_DB=collectdb`
- Exposed PostgreSQL on `5432:5432`.
- Added persistent volume `collectb-postgres-data`.
- Started the container with Docker Compose and confirmed it is running.

## 2026-08-30 17:46 (+03:00)
- Added this ongoing `description.md` log as requested.

## 2026-08-30 18:00 (+03:00)
- Read `C:\private\Colletb\Collectable Platform Design & Tech Stack.docx` and extracted the platform direction.
- Core direction: a modular Spring Boot platform for authenticated digital collectibles with PostgreSQL, Redis, OpenSearch, Kafka, S3/CloudFront, Polygon ERC-721 proof, and custodial wallets.
- MVP focus: brand collection creation, collectible templates, ADC issuance, custodial assignment, blockchain proof registration, and collector verification.
- Important domain rules: ADCs are the owned asset; collections/templates are brand/catalog definitions; digital passports are versioned snapshots; blockchain is the proof layer, not the full data store.

## 2026-08-30 18:02 (+03:00)
- Foundation phase defined as Identity, Brand, and Catalog.
- Initial scope: identity basics, brand management, collection creation, collectible template creation, media asset metadata/reference, and template lifecycle `DRAFT → APPROVED → PUBLISHED`.
- Reason: this is the product-definition layer, and it must exist before any issuance flow can work.

## 2026-08-30 18:04 (+03:00)
- Built a Liquibase changelog for the foundation stage under `src/main/resources/db/changelog/`.
- Added a master changelog and a foundation changeset covering `platform_user`, `brand`, `brand_user`, `collection`, `media_asset`, and `collectible_template`.
- Configured `spring.liquibase.change-log` in `application.properties` so the changelog path is ready for future database wiring.

## 2026-08-30 18:12 (+03:00)
- Wired Liquibase to run automatically on application startup against the `collectb` PostgreSQL container.
- Added dependencies to `pom.xml`: `spring-boot-starter-jdbc`, `spring-boot-liquibase`, `liquibase-core`, `postgresql` (runtime driver).
  - Note: Spring Boot 4.x split Liquibase autoconfiguration out of `spring-boot-autoconfigure` into a dedicated `spring-boot-liquibase` module — this module is required in addition to `liquibase-core`, otherwise migrations silently never run (no errors, no logs).
- Added datasource config to `application.properties`: `spring.datasource.url/username/password/driver-class-name` pointing at `jdbc:postgresql://localhost:5432/collectdb` with the `collectdb/abc123` credentials, plus `spring.liquibase.enabled=true`.
- Verified end-to-end: built the jar, started the app against the running `collectb` container, confirmed via app logs and `docker exec collectb psql` that all 7 changesets ran and created `platform_user`, `brand`, `brand_user`, `collection`, `media_asset`, `collectible_template` (plus Liquibase's own `databasechangelog`/`databasechangeloglock` tracking tables).

## 2026-08-30 18:45 (+03:00)
- Re-read design doc section 2.2 "MVP Scope and Non-Goals" to focus current work.
- MVP definition: a licensed brand creates a collection, issues blockchain-backed ADCs, assigns them to custodial collector accounts, and collectors verify authenticity/ownership/provenance without needing blockchain knowledge.
- Explicitly deferred (non-goals) until core issuance/custody/ownership/verification/registry flows are proven: full marketplace, auctions, complex trading, AI recommendations, multi-chain support, advanced fraud detection.
- Implication for build order: after Foundation (Identity/Brand/Catalog), next priority is Collector accounts → Custodial wallets → ADC issuance → Blockchain proof registration → Ownership/verification. Marketplace/Trading/AI work is out of scope for now.

## 2026-08-30 18:47 (+03:00)
- Started Collector Service (Collector accounts) per user decision, following the MVP build order above.
- Added `002-collector-service.xml` Liquibase changeset: new `collector` table linked 1:1 to `platform_user` via `user_id` FK.
- Fields: `collector_id`, `user_id`, `display_name`, `account_status` (ACTIVE/SUSPENDED/CLOSED/UNDER_REVIEW), `kyc_status` (NOT_STARTED/PENDING/VERIFIED/REJECTED), `eligibility_status`, `onboarding_status`, `preferences` (JSONB), timestamps.
- Registered the new changeset in `db.changelog-master.xml`.
- Verified end-to-end: rebuilt jar, ran app against the `collectb` container, confirmed via logs and `docker exec collectb psql -c "\d collector"` that the table, FK, unique constraint, and indexes were created correctly, and that previously-applied changesets were untouched (idempotent).

## 2026-08-30 19:01 (+03:00)
- Detected that `Collectable Platform Design & Tech Stack.docx` was updated (new section 2.2 "First Design Step: Identity Basics" replacing the old MVP Scope section, which moved to 2.3). Re-extracted the doc to pick up the change.
- Design doc now recommends Identity be built first, with core tables: `platform_user` (+ `actor_type`, `last_login_at`), `identity_credential`, `role`, `permission`, `role_permission`, `role_assignment`.
- Added `003-identity-role-model.xml` Liquibase changeset to align the schema with this recommendation:
  - Added `actor_type` (COLLECTOR/BRAND_USER/PLATFORM_ADMIN/SUPPORT_USER/SERVICE_ACCOUNT/SYSTEM) and `last_login_at` to `platform_user`.
  - Moved authentication secrets out of `platform_user` into a new `identity_credential` table (`provider`, `credential_type`, `secret_hash` extension, `status`, `last_used_at`) and dropped `platform_user.password_hash`.
  - Added `role`, `permission`, `role_permission` (join table), and `role_assignment` (scoped: `scope_type`/`scope_id` for platform-wide, brand-specific, or collector-specific access) tables for RBAC.
- Registered the changeset in the master changelog, rebuilt, and verified via app logs and `docker exec collectb psql` that all 7 new changesets applied cleanly and `platform_user` now reflects the updated column set.

## 2026-08-30 19:07 (+03:00)
- Consolidated the Liquibase changelogs: replaced the historical add/drop-column sequence (001 foundation, 002 collector, 003 identity-role) with 3 clean logical changesets matching the doc's recommended build order (Identity first):
  - `001-identity.xml`: `pgcrypto` extension, `platform_user` (final column set including `actor_type`/`last_login_at`, no `password_hash`), `identity_credential`, `role`, `permission`, `role_permission`, `role_assignment`.
  - `002-brand-catalog.xml`: `brand`, `brand_user`, `collection`, `media_asset`, `collectible_template`.
  - `003-collector.xml`: `collector`.
- Deleted the old changelog files and updated `db.changelog-master.xml` to include the 3 new files.
- Wiped the database completely (`docker compose down -v` removed the container and volume) and recreated it fresh via `docker compose up -d postgres`.
- Rebuilt the jar and ran the app against the fresh database: all 13 changesets applied successfully in one pass (no intermediate add/drop steps), producing the same final 14-table schema as before (6 domain tables from identity, 5 from brand/catalog, 1 collector, plus Liquibase's 2 tracking tables). Verified via `docker exec collectb psql -c "\dt"`.

## 2026-08-30 19:33 (+03:00)
- User asked to re-check section 2.2 of the design doc again and update the DB accordingly, wiping and recreating tables from scratch.
- Detected the docx had been edited again (grew from 1842 to 1965 extracted lines). Section 2.2 "First Design Step: Identity Basics" expanded from ~78 lines to ~201 lines (now lines 260-461), pushing "MVP Scope and Non-Goals" to section 2.3.
- Read the full expanded 2.2 content. It adds narrative/reasoning text (an informal walkthrough of why `role_assignment` exists, example rows, and a "Minimum Identity Domain Objects" summary table) but the **authoritative "Identity Tables and Role Model" table** (the final structured recommendation) is unchanged in structure and matches our existing schema exactly:
  - `platform_user`: user_id, email, display_name, actor_type, account_status, created_at, last_login_at
  - `identity_credential`: credential_id, user_id, provider, credential_type, status, created_at, last_used_at
  - `role`: role_id, role_name, description, role_type, is_privileged
  - `permission`: permission_id, permission_key, resource_type, action, description
  - `role_permission`: role_permission_id, role_id, permission_id
  - `role_assignment`: role_assignment_id, user_id, role_id, scope_type, scope_id, status, assigned_at, assigned_by
- Only new detail: the doc now lists `COMPLIANCE_USER` as an additional example `actor_type` value (alongside COLLECTOR, BRAND_USER, PLATFORM_ADMIN, SUPPORT_USER, SERVICE_ACCOUNT, SYSTEM). No column/table changes were structurally required; added a documentation comment above `platform_user` in `001-identity.xml` listing the full recommended `actor_type` value set for clarity.
- Per explicit request, wiped the database completely again (`docker compose down -v` + `docker compose up -d postgres`), rebuilt the jar, and ran the app against the fresh database. All 13 changesets applied cleanly in one pass; verified the same final 14-table schema via `docker exec collectb psql -c "\dt"`.

## 2026-08-30 19:41 (+03:00)
- User asked to look again at section "2.2.2 Identity Tables and Role Model" and reconstruct the Liquibase changelog accordingly.
- Detected the docx had been substantially rewritten/reorganized (shrank from 1965 to 651 extracted lines; the whole "2. High-Level Platform Design" section was restructured into numbered subsections). Re-extracted to the session text dump.
- Section 2.2 is now "First Design Step: Identity Implementation Milestone" with subsections 2.2.1-2.2.7. The relevant subsection **2.2.2 Identity Tables and Role Model** gives an updated, more detailed `platform_user`/`identity_credential` field list:
  - `platform_user` recommended fields now include: user_id, email, display_name, actor_type, account_status, **email_verified_at**, created_at, updated_at, last_login_at, **created_by**, **disabled_reason**, **version** (new fields bolded).
  - `identity_credential` recommended fields now include: credential_id, user_id, provider, credential_type, **credential_ref**, status, created_at, last_used_at (new field bolded; `secret_hash` remains our pragmatic addition for MVP password auth, not in the doc's list).
  - `role`, `permission`, `role_permission`, `role_assignment` table structures are unchanged from before.
- Updated `001-identity.xml`:
  - Added `email_verified_at TIMESTAMPTZ` (nullable) to `platform_user`.
  - Added `created_by UUID` (nullable, self-referencing FK to `platform_user.user_id`, `ON DELETE SET NULL`) via a new changeset `001-02b-platform-user-self-fk` (added as a separate changeset since Liquibase's `createTable` cannot self-reference a not-yet-committed table in the same statement).
  - Added `disabled_reason TEXT` (nullable) to `platform_user`.
  - Added `version BIGINT NOT NULL DEFAULT 0` to `platform_user` for optimistic locking.
  - Added `credential_ref VARCHAR(255)` (nullable) to `identity_credential`, documented as distinct from `secret_hash` (opaque external reference vs. local password hash).
  - Updated the top-of-file comment to reference the correct doc section number (2.2.2) and milestone name.
- Per explicit request, wiped the database completely (`docker compose down -v` + `docker compose up -d postgres`), rebuilt the jar, and ran the app against the fresh database. All 14 changesets (one more than before, due to the new self-FK changeset) applied cleanly in one pass. Verified via `docker exec collectb psql -c "\d platform_user"` and `"\d identity_credential"` that all new columns and the self-referencing FK are present as expected.

## 2026-08-30 19:44 (+03:00)
- User asked to remove `brand_user`.
- Rationale: brand membership/role assignment is already fully modeled via `role_assignment` (scope_type=BRAND, scope_id=brand_id, role_id -> role.role_name e.g. BRAND_ADMIN/BRAND_VIEWER/BRAND_EDITOR) in the Identity domain (per 2.2.2). A separate `brand_user` table would duplicate that mapping with a second, inconsistent membership model.
- Removed changeset `002-02-brand-user` (table `brand_user` and its FKs/index) from `002-brand-catalog.xml`, replaced with an explanatory comment. Left the other changeset IDs (`002-03` onward) unchanged since IDs don't need to be resequenced.
- Wiped the database (`docker compose down -v` + `docker compose up -d postgres`), rebuilt the jar, and ran the app against the fresh database. All 13 changesets (one fewer than before) applied cleanly; verified via `docker exec collectb psql -c "\dt"` that `brand_user` is gone and all 11 remaining domain tables plus Liquibase's 2 tracking tables are present.

## 2026-08-30 21:27 (+03:00)
- User asked to create an SQL format of all the table DDLs.
- Clarified scope: user wants a separate plain `schema.sql` file with raw DDL (not a conversion of the Liquibase XML changelogs to Liquibase's SQL changeset format). Liquibase XML remains the authoritative migration mechanism.
- Generated the DDL by running `docker exec collectb pg_dump -U collectdb -d collectdb --schema-only --no-owner --no-privileges -T databasechangelog -T databasechangeloglock` against the live database, for accuracy against the actual applied schema.
- Wrote `src/main/resources/db/schema.sql`: a clean, hand-formatted, commented reference DDL file (not executed by the app) covering all 11 domain tables grouped by domain (Identity: platform_user, identity_credential, role, permission, role_permission, role_assignment; Brand/Catalog: brand, collection, media_asset, collectible_template; Collector: collector), including the pgcrypto extension, all primary keys, unique constraints, foreign keys, and indexes. Includes a header note explaining it's a reference snapshot regenerated from Liquibase output, and comments matching the design doc rationale (e.g. no `brand_user` because that's modeled via `role_assignment`).
- Validated the file by executing it against a scratch Postgres schema (`ddl_check`) inside the same container: all 11 tables, indexes, and constraints created with zero errors, then dropped the scratch schema to clean up.

## 2026-08-30 21:31 (+03:00)
- User asked to create an enum named `actor_type` with values COLLECTOR, BRAND_USER, PLATFORM_ADMIN, SUPPORT_USER, COMPLIANCE_USER, SERVICE_ACCOUNT, SYSTEM.
- Added a new changeset `001-01b-actor-type-enum` in `001-identity.xml` (right after the pgcrypto extension, before `platform_user` is created) that runs `CREATE TYPE actor_type AS ENUM (...)` with all 7 values via raw SQL (Liquibase has no native cross-DB enum abstraction, so `<sql>`/`<rollback>` is used, gated by a `postgresql`-only `<preConditions>` like the pgcrypto changeset).
- Changed `platform_user.actor_type` column type from `VARCHAR(30)` to the new `actor_type` enum type (default remains `'COLLECTOR'`). This enforces the allowed values at the database level instead of relying on application-level validation.
- Since this modified an already-applied changeset (`001-02-platform-user`), wiped the database (`docker compose down -v` + `docker compose up -d postgres`), rebuilt the jar, and ran the app against the fresh database. All 14 changesets applied cleanly in order (enum created before the table that uses it). Verified via `docker exec collectb psql -c "\dT+ actor_type"` (all 7 values present) and `"\d platform_user"` (column type `actor_type`, default `'COLLECTOR'::actor_type`).
- Updated `src/main/resources/db/schema.sql` to match: added the `CREATE TYPE actor_type AS ENUM (...)` statement before `platform_user`, and changed the column type in the table definition from `VARCHAR(30)` to `actor_type`.

## 2026-08-30 22:38 (+03:00)
- User asked to fix `src/main/resources/db/changelog/changes/insert.sql`.
- Original file had several bugs: `cast(1)` for `user_id` (invalid syntax; `user_id` is UUID, not usable via a bare integer cast), `created_by = 1` (not a valid UUID; also this is the first user so it should have no creator), `disabled_reason = ''` (should be NULL for an ACTIVE account), and `version = 1` (should match the schema default of 0 for a newly created row).
- Fixed: `user_id` -> `gen_random_uuid()`, `created_by` -> `NULL`, `disabled_reason` -> `NULL`, `version` -> `0`. Verified by executing the corrected insert against the live `collectdb` database - succeeded and returned a well-formed row.

## 2026-08-30 22:52 (+03:00)
- User asked whether a native Postgres enum for `actor_type` is a good idea, given how frequently the design doc (and thus the schema) is changing.
- Advised switching to `VARCHAR(30)` + `CHECK` constraint instead: Postgres enums are add-only (no `DROP VALUE`/rename), require raw SQL in Liquibase (no cross-DB abstraction), and are riskier to evolve mid-project than a `CHECK` constraint, which can be dropped/recreated in a single reversible `ALTER TABLE` statement. User agreed to switch.
- Reverted `001-identity.xml`: removed the `001-01b-actor-type-enum` changeset (`CREATE TYPE actor_type AS ENUM (...)`), reverted `platform_user.actor_type` column type from `actor_type` back to `VARCHAR(30)`, and added a new changeset `001-02c-platform-user-actor-type-check` that adds `ck_platform_user_actor_type CHECK (actor_type IN ('COLLECTOR','BRAND_USER','PLATFORM_ADMIN','SUPPORT_USER','COMPLIANCE_USER','SERVICE_ACCOUNT','SYSTEM'))` via raw SQL with a rollback.
- Wiped the database (`docker compose down -v` + `docker compose up -d postgres`), rebuilt the jar, and ran the app against the fresh database. All 14 changesets applied cleanly. Verified via `docker exec collectb psql -c "\d platform_user"` that `actor_type` is `character varying(30)` again with the new CHECK constraint present, and confirmed via `\dT+ actor_type` that no leftover enum type exists.
- Updated `src/main/resources/db/schema.sql` to match: removed the `CREATE TYPE actor_type AS ENUM` statement, reverted the `platform_user.actor_type` column back to `VARCHAR(30)`, and added the equivalent `ck_platform_user_actor_type CHECK (...)` constraint inline in the table definition.
- Re-ran the (previously edited by the user) `insert.sql` against the freshly wiped database - it now contains 3 seed rows (`mora`/COLLECTOR as the root user with no creator, `moshe`/BRAND_USER and `omri`/COLLECTOR both referencing `mora` as `created_by`) and inserted cleanly with the new CHECK-constraint-based schema.

## 2026-08-30 23:00 (+03:00)
- User asked to create `actor_type` as a Java enum (COLLECTOR, BRAND_USER, PLATFORM_ADMIN, SUPPORT_USER, COMPLIANCE_USER, SERVICE_ACCOUNT, SYSTEM).
- No domain packages existed yet in the codebase (only `CollectbApplication.java` in the root package), so created a new `com.example.collectb.identity.model` package to house Identity-domain model types, mirroring the DB's Identity domain.
- Created `src/main/java/com/example/collectb/identity/model/ActorType.java`: a plain Java enum with all 7 values, each documented with a short Javadoc description, plus a class-level comment cross-referencing the `platform_user.actor_type` column and the `ck_platform_user_actor_type` CHECK constraint in `001-identity.xml`/`schema.sql`, with a note to keep both in sync if either changes.
- Verified with `mvnw compile` - built cleanly with no errors.

## 2026-08-30 23:02 (+03:00)
- User asked to create `AccountStatus` as a Java enum (PENDING_VERIFICATION, ACTIVE, LOCKED, DISABLED, SUSPENDED, DELETED).
- Created `src/main/java/com/example/collectb/identity/model/AccountStatus.java` alongside `ActorType`, following the same documentation pattern (Javadoc per value, class-level cross-reference to `platform_user.account_status`). Note: unlike `actor_type`, the `account_status` column currently has no DB-level CHECK constraint, so this enum is currently the only place these values are enforced -- flagged in the Javadoc for future alignment if a CHECK constraint is added.
- Verified with `mvnw compile` - built cleanly with no errors.

## 2026-08-30 23:26 (+03:00)
- User asked to expand `identity_credential` per a provided PlantUML diagram covering `PlatformUser`/`IdentityCredential` plus four new enums: `CredentialProvider` (LOCAL, GOOGLE, APPLE, BRAND_SSO, SERVICE_CREDENTIAL, PASSKEY), `CredentialType` (PASSWORD, OIDC, SAML, MFA_FACTOR, API_CLIENT, PASSKEY), `CredentialStatus` (PENDING_VERIFICATION, ACTIVE, LOCKED, REVOKED, EXPIRED, DISABLED), `MfaFactorType` (TOTP, SMS, EMAIL_OTP, WEBAUTHN).
- Re-checked the design doc's `identity_credential` section first (per the standing instruction to sync with the doc) - confirmed the docx has not changed since the last read (same mtime/size), and its minimal field list for `identity_credential` is unchanged. The new PlantUML model is an explicit user-provided extension beyond the doc, similar to the earlier `secret_hash` addition.
- Rewrote changeset `001-03-identity-credential` in `001-identity.xml` to add: `provider_subject`, renamed `secret_hash` -> `password_hash`, added `password_algorithm`, `mfa_factor_type`, `mfa_enabled`, `updated_at`, `expires_at`, `revoked_at`, `revoked_reason`, `version`. Changed `provider` default from `PASSWORD` to `LOCAL` and `status` default from `ACTIVE` to `PENDING_VERIFICATION` to match the new model. Added a new changeset `001-03b-identity-credential-checks` with CHECK constraints (`ck_identity_credential_provider`, `ck_identity_credential_credential_type`, `ck_identity_credential_status`, `ck_identity_credential_mfa_factor_type`) enforcing the four new enums' value sets, consistent with the earlier VARCHAR+CHECK decision for `actor_type` (not native Postgres enums, since these sets may still evolve).
- Created four new Java enums in `com.example.collectb.identity.model`: `CredentialProvider.java`, `CredentialType.java`, `CredentialStatus.java`, `MfaFactorType.java`, each with Javadoc cross-referencing the corresponding DB column/CHECK constraint.
- Wiped the database (`docker compose down -v` + `docker compose up -d postgres`), rebuilt the jar, and ran the app against the fresh database. All 15 changesets applied cleanly. Verified via `docker exec collectb psql -c "\d identity_credential"` that all new columns and CHECK constraints are present exactly as expected.
- Updated `src/main/resources/db/schema.sql` to match the new `identity_credential` structure (all new columns and CHECK constraints inline). Re-validated the whole file by executing it against a scratch `ddl_check` schema - all 11 tables created with zero errors.
- Re-ran `insert.sql` (unaffected - it only inserts into `platform_user`) against the fresh database to restore the 3 seed rows.

## 2026-08-30 23:42 (+03:00)
- User asked to add an `identity_credential` insert for Assaf Aharoni: `credential_type = PASSWORD`, password `Abc123` hashed with argon2id, and to also store the algorithm marker (e.g. `{argon2}$argon2id$v=19$m=65536,t=3,p=2$...`).
- Generated a real argon2id hash for `Abc123` using Python's `argon2-cffi` library (installed via pip for this purpose) with `time_cost=3, memory_cost=65536, parallelism=2` -> `$argon2id$v=19$m=65536,t=3,p=2$xXmfOUrjh4spQIeHxw7UFQ$nhEqY5Po8+tsxyHM5Weo5oTmx06zU2+/OTxokz9Ue7w`. Verified the hash correctly validates against `Abc123` using `PasswordHasher.verify`.
- Added a new `insert into identity_credential (...)` statement to `insert.sql` for `user_id = 0cb0d47c-be9c-4a3d-8ac3-83715dd4fb52` (Assaf): `provider = LOCAL`, `credential_type = PASSWORD`, `status = ACTIVE`, `mfa_enabled = false`, `version = 0`.
  - `password_hash` stores the argon2id PHC-formatted hash prefixed with a Spring-Security-style `{argon2}` algorithm marker (`{argon2}$argon2id$v=19$m=65536,t=3,p=2$...`), so a `DelegatingPasswordEncoder`-style scheme can select the right verifier purely from the stored string.
  - `password_algorithm` additionally stores the plain algorithm name `argon2id`, redundant with the marker but convenient for reporting/migration without needing to parse the hash string.
- Verified end-to-end: cleared `identity_credential`/`platform_user`, re-ran the full `insert.sql` against the live database - all 4 inserts (3 `platform_user` + 1 `identity_credential`) succeeded, and the resulting row's `password_hash`/`password_algorithm`/`status` match expectations via `docker exec collectb psql`.

## 2026-08-30 23:52 (+03:00)
- User asked to check the uniqueness of `identity_credential`, having noticed the same insert could be run more than once (a re-run of the seed script would silently duplicate rows).
- Reviewed current constraints (`\d identity_credential`): only a PK on `credential_id` and an FK/index on `user_id` - no uniqueness guard at all.
- Added a new changeset `001-03c-identity-credential-unique` in `001-identity.xml` creating `uq_identity_credential_identity`, a unique index on `(user_id, provider, credential_type, COALESCE(provider_subject,''), COALESCE(credential_ref,''), COALESCE(mfa_factor_type,''))`. Used `COALESCE` so two rows both leaving an optional column NULL (e.g. two plain PASSWORD credentials) are still treated as duplicates, while genuinely distinct credentials (different MFA factor type, different linked OIDC subject, different API client ref) remain allowed for the same user.
- Updated `schema.sql` with the equivalent `CREATE UNIQUE INDEX` statement.
- Wiped the database, rebuilt, and ran the app - all changesets (now 16) applied cleanly.
- Verified behavior with manual tests: (1) re-inserting the exact same Assaf `LOCAL`/`PASSWORD` credential now fails with `duplicate key value violates unique constraint "uq_identity_credential_identity"`; (2) inserting two distinct `MFA_FACTOR` credentials (`TOTP` and `SMS`) for the same user both succeeded, confirming legitimate multi-credential scenarios are unaffected. Removed the test MFA rows afterward to keep seed data clean.

## 2026-08-31 00:09 (+03:00)
- User asked to add example seed data for `role`, `permission`, and `role_permission` to `insert.sql` (to be run by the user against the DB themselves).
- Re-checked design doc section 2.2.2 "Identity Tables and Role Model" (doc unchanged since last read) for the recommended role catalog and permission model, and used it as the basis for the seed data:
  - **Roles** (8, matching the doc's example list exactly): `COLLECTOR`, `BRAND_VIEWER`, `BRAND_EDITOR`, `BRAND_ADMIN`, `PLATFORM_ADMIN`, `SUPPORT_AGENT`, `COMPLIANCE_OFFICER`, `SERVICE_ACCOUNT`. Each given a `role_type` matching its `role_assignment.scope_type` grouping (`COLLECTOR`, `BRAND`, `PLATFORM`, `SUPPORT`, `COMPLIANCE`, `SERVICE`) and `is_privileged = true` for `BRAND_ADMIN`, `PLATFORM_ADMIN`, `COMPLIANCE_OFFICER`, `SERVICE_ACCOUNT` (per doc 2.2.3/2.2.4 step-up-auth guidance for privileged/cross-scope actions).
  - **Permissions** (10, `RESOURCE:ACTION` key convention): `COLLECTOR_PROFILE:READ/WRITE`, `BRAND_COLLECTION:READ/WRITE`, `BRAND_TEMPLATE:APPROVE`, `PLATFORM_BRAND:MANAGE`, `PLATFORM_IDENTITY:MANAGE`, `SUPPORT_USER:VIEW`, `COMPLIANCE_AUDIT:VIEW`, `SERVICE_API:INVOKE`.
  - **role_permission** (13 mappings): looked up via `role_name`/`permission_key` in a `SELECT ... JOIN ... WHERE (role_name, permission_key) IN (...)` rather than hard-coded UUIDs, since both `role_id` and `permission_id` are server-generated (`gen_random_uuid()`).
- Verified by clearing `role_permission`/`permission`/`role`/`identity_credential`/`platform_user` and re-running the entire `insert.sql` against the live database - all statements succeeded (8 roles, 10 permissions, 13 mappings), and a join query confirmed every mapping resolved to the expected role/permission pair.

## 2026-08-31 00:20 (+03:00)
- User asked to add sample `role_assignment` data to `insert.sql`.
- Added 3 role assignments, each looked up by email/role_name (not hard-coded UUIDs), matching design doc 2.2.2's rule that `role_assignment` answers "what can the actor do and in which scope":
  - Assaf (`admin@example.com`) -> `PLATFORM_ADMIN` role, `scope_type = PLATFORM`, `scope_id = NULL` (PLATFORM is a single global scope), `assigned_by = NULL` since he is the root seed user (self/system-bootstrapped, no human assigner).
  - Satoshi (`Satoshi@example.com`) -> `BRAND_ADMIN` role, `scope_type = BRAND`, `scope_id` set to an illustrative placeholder UUID (`11111111-1111-1111-1111-111111111111`) since no `brand` rows are seeded yet - flagged in a comment to be replaced with a real `brand.brand_id` once brand seed data exists. `assigned_by = Assaf`.
  - Omri (`omri@example.com`) -> `COLLECTOR` role, `scope_type = COLLECTOR`, `scope_id = NULL` (a collector's own `user_id` already identifies their scope; no separate `collector` table row seeded yet). `assigned_by = Assaf`.
- Verified end-to-end: cleared `role_assignment`/`role_permission`/`permission`/`role`/`identity_credential`/`platform_user` and re-ran the entire `insert.sql` against the live database - all statements succeeded, and a join query confirmed all 3 assignments resolved to the correct user/role/scope/assigned_by combinations.

## 2026-08-31 00:55 (+03:00) - Authentication layer (Spring Authorization Server, OAuth2/OIDC, JWT)
- User asked to move to the Authentication layer: "Spring Authorization Server, OAuth2, OpenID Connect, JWT access tokens, refresh tokens, MFA integration."
- Asked and got answers to 4 design decisions before starting: persistence via Spring Data JPA/Hibernate; Authorization Server embedded in the same Spring Boot app (not a separate service) for the MVP; login/grant strategy = Authorization Code + PKCE with a hosted login form (no deprecated password/ROPC grant); MFA scope = build core OAuth2/OIDC/JWT/refresh-token flow now, MFA itself as a stubbed claim/hook only (no real TOTP/SMS challenge yet).
- **JPA layer**: added `spring-boot-starter-data-jpa`, `spring-boot-starter-security`, `spring-security-oauth2-authorization-server`, `spring-security-test` to `pom.xml` (removed the now-redundant `spring-boot-starter-jdbc`, brought in transitively by the JPA starter). Created JPA entities mirroring every existing Liquibase-managed identity table (`PlatformUser`, `IdentityCredential`, `Role`, `Permission`, `RoleAssignment`, `RolePermission`) plus matching Spring Data repositories, using `@Enumerated(EnumType.STRING)` for all enum-backed VARCHAR+CHECK columns. Set `spring.jpa.hibernate.ddl-auto=none` and `spring.jpa.open-in-view=false` in `application.properties` - Liquibase remains the sole schema owner, JPA never auto-generates/alters tables.
- **Authentication principal**: created `PlatformUserPrincipal` (custom `UserDetails`) carrying `userId`, `actorType`, `accountStatus`, resolved role names, resolved permission keys, and a list of per-assignment `ScopeGrant(roleName, scopeType, scopeId)` records (so a user's brand-scoped roles are preserved, not flattened) plus an `mfaEnabled` stub flag. `PlatformUserDetailsService` loads a user by email, finds their active `PASSWORD` credential, and resolves roles/permissions/scope grants via `role_assignment -> role -> role_permission -> permission`.
- **Password encoding**: `PasswordEncoderConfig` configures a `DelegatingPasswordEncoder` defaulting to `argon2` for both encoding and verification, with params `(saltLength=16, hashLength=32, parallelism=2, memory=65536 KiB, iterations=3)` matching the seed data's hash. Discovered at runtime that Spring Security's Argon2 encoder needs BouncyCastle (`org.bouncycastle.crypto.params.Argon2Parameters`) which is **not** a transitive dependency of `spring-boot-starter-security` - had to add `org.bouncycastle:bcprov-jdk18on:1.84` explicitly, otherwise login fails at runtime with `ClassNotFoundException` (compiles fine, only fails when a password is actually verified).
- **OAuth2/OIDC infrastructure schema**: added Liquibase changeset `004-oauth2-authorization-server.xml` creating `oauth2_registered_client`, `oauth2_authorization`, `oauth2_authorization_consent` - the official Spring Authorization Server JDBC schema (extracted directly from the resolved `spring-security-oauth2-authorization-server` jar's own `.sql` schema scripts, one per table) adapted for PostgreSQL per that script's own instructions: all `blob` columns changed to `text`, all `timestamp` columns changed to `timestamp with time zone` (so token issued/expiry instants are stored/compared correctly regardless of session time zone), and initially missed two columns (`post_logout_redirect_uris` on `oauth2_registered_client`, plus the device/user-code columns on `oauth2_authorization`) that had to be added back in a follow-up fix once startup errors revealed `JdbcRegisteredClientRepository`/`JdbcOAuth2AuthorizationService` expect the full fixed column set even though this MVP doesn't use the device-code grant.
- **Version/API discovery**: found that this project's resolved `spring-security-oauth2-authorization-server` version is **7.1.1**, bundled directly into core Spring Security (not the older standalone 0.4.x/1.x project the public docs and most tutorials describe). Package layout changed significantly: the config/configurer classes moved into `spring-security-config` under `org.springframework.security.config.annotation.web.configuration.OAuth2AuthorizationServerConfiguration` and `...configurers.oauth2.server.authorization.OAuth2AuthorizationServerConfigurer`; `HttpSecurity` now has a built-in `.oauth2AuthorizationServer(Customizer<...>)` method (the old `applyDefaultSecurity(http)` static helper and `.with(configurer, customizer)` pattern from older versions no longer apply). Used `javap` against the actual resolved jars (not cached older versions still present in the local Maven repo from unrelated work) to confirm the real API surface before writing code.
- **`AuthorizationServerConfig`**: two `SecurityFilterChain` beans - order 1 protects the AS endpoints themselves (`/oauth2/authorize`, `/oauth2/token`, `/oauth2/jwks`, OIDC discovery/userinfo/logout) via `http.oauth2AuthorizationServer(as -> as.oidc(Customizer.withDefaults()))`, redirecting unauthenticated HTML requests to `/login`; order 2 protects everything else with form login. Also defines: `RegisteredClientRepository`/`OAuth2AuthorizationService`/`OAuth2AuthorizationConsentService` beans backed by the new JDBC tables; `AuthorizationServerSettings` (issuer from `collectb.oauth2.issuer-uri`); an in-memory RSA `JWKSource` generated fresh at every startup (explicitly documented as **not production-safe** - keys are lost on restart and there's no rotation; flagged for replacement with a managed secret store before production); and the `JwtDecoder` bean via the still-present `OAuth2AuthorizationServerConfiguration.jwtDecoder(...)` static helper.
- **`JwtClaimsCustomizerConfig`**: an `OAuth2TokenCustomizer<JwtEncodingContext>` bean adding custom claims to both access tokens and ID tokens (per design doc 2.2.3 "Token and Session Design"): `user_id`, `actor_type`, `roles`, `permissions`, `scopes` (the `ScopeGrant` list, so brand-scoped multi-role users are represented correctly), `auth_strength` (hardcoded `"pwd"` for now - a real step-up-auth signal is a TODO), `mfa_required` (from `IdentityCredential.mfaEnabled` - a stub only, no real MFA challenge yet), and `correlation_id` (a fresh random UUID per token - not yet tied to a real request-scoped correlation ID). Never includes the password hash or other credential internals.
- **`Oauth2ClientSeeder`**: a `CommandLineRunner` that registers a first-party public PKCE client `collectb-web` on startup if it doesn't already exist (`client_authentication_method = none`, `authorization_code` + `refresh_token` grants, `require-proof-key = true`, no client secret, 15 min access tokens / 30 day refresh tokens, no reuse of refresh tokens). Done in code rather than a raw SQL insert because `client_settings`/`token_settings` are Spring-internal JSON documents whose exact shape shouldn't be hand-maintained.
- **Runtime fixes found only by actually running the app** (none of these surfaced at compile time): (1) `NoClassDefFoundError: org.apache.commons.logging.LogFactory` at startup - Spring Framework 7 dropped the `spring-jcl` shim but `SpringApplication` still calls into `commons-logging` directly, so `commons-logging` had to be added as an explicit dependency; (2) the BouncyCastle/Argon2 gap described above; (3) the OAuth2 schema missing-columns gap described above; (4) a `tools.jackson...InvalidTypeIdException: Could not resolve type id 'com.example.collectb.identity.security.PlatformUserPrincipal'` when exchanging an authorization code for a token - `JdbcOAuth2AuthorizationService`'s default Jackson-based row mapper (`JsonMapperOAuth2AuthorizationRowMapper`/`JsonMapperOAuth2AuthorizationParametersMapper`) serializes the whole `Authentication` (including our custom principal class) into the `oauth2_authorization` table as polymorphic JSON, and its default `PolymorphicTypeValidator` refuses to deserialize a project-specific class it doesn't know about - **left as an open follow-up** (needs either a custom mixin/allow-listed `JsonMapper` passed into `JdbcOAuth2AuthorizationService`, or storing a minimal safe principal representation) rather than fixed in this pass.
- **Verified end-to-end** (aside from the above open Jackson issue): wiped and rebuilt the database so changeset `004` (and its column fix) applied cleanly; started the app and confirmed via `curl`: `/.well-known/openid-configuration` and `/oauth2/jwks` both return correct metadata/keys; the `collectb-web` client is seeded correctly in `oauth2_registered_client`; a full authorization_code+PKCE browser-style flow (via PowerShell driving `/login` with a CSRF token, then `/oauth2/authorize`) against the seeded user `admin@example.com`/`Abc123` successfully authenticates and returns an authorization code redirect to the client's redirect URI - confirming the login form, argon2id password verification, and PKCE challenge/redirect all work correctly together. The final code-for-token exchange step hit the Jackson issue above and was not completed in this pass.

## 2026-09-18 17:46 (+03:00) - Multi-module Maven restructuring
- User asked to reorganize the project into multiple modules "with variety of responsibilities," per the design doc's explicit architecture guidance (re-read section: "The platform will be implemented as a modular platform... divided into clear bounded contexts: identity, brand management, catalog, ADC lifecycle, ownership, custody, blockchain registry, marketplace, trading, notification, and audit... a modular monolith with strong internal boundaries"), specifically calling out that the identity service will be depended on by many other future modules.
- Confirmed the target layout via `ask_user` before restructuring: a parent/aggregator POM (packaging `pom`) managing shared dependency versions, plus two initial modules - `collectb-identity` (a plain library jar: JPA entities/repositories, `PlatformUserPrincipal`/`PlatformUserDetailsService`, password encoding, and the entire Spring Authorization Server/OAuth2/OIDC/JWT configuration - everything under `com.example.collectb.identity.*`) and `collectb-platform-api` (the actual deployable Spring Boot app: `CollectbApplication` main class, `application.properties`, and the Liquibase changelog/seed data - since all bounded contexts currently share one PostgreSQL database for the MVP).
- Rationale for putting the Authorization Server config itself (not just entities/repositories) inside `collectb-identity` rather than `collectb-platform-api`: per the design doc, "Identity Service" (issuing/validating OAuth2/OIDC tokens) is itself one of the platform's core bounded-context services - the fact that it's currently *embedded* in the same deployable Platform API jar for MVP simplicity is a deployment-topology choice, not a domain boundary; keeping all of it in `collectb-identity` means a future extraction of Identity into its own microservice only requires moving one Maven module, not re-splitting config classes out of a shared app module.
- Restructured on disk (all pure `git mv`-equivalent moves, no code changes needed since packages were already correctly namespaced under `com.example.collectb.identity.*`):
  - `collectb-identity/src/main/java/com/example/collectb/identity/{entity,model,repository,security,config}/**` - all 6 JPA entities, all 6 enums, all 5 repositories, the 2 security classes, and all 4 config classes (`AuthorizationServerConfig`, `JwtClaimsCustomizerConfig`, `Oauth2ClientSeeder`, `PasswordEncoderConfig`).
  - `collectb-platform-api/src/main/java/com/example/collectb/CollectbApplication.java` (main class) and `collectb-platform-api/src/test/java/com/example/collectb/CollectbApplicationTests.java`.
  - `collectb-platform-api/src/main/resources/**` - `application.properties`, `db/schema.sql`, and the full `db/changelog/` tree (master changelog + all 4 changesets + `insert.sql`), unchanged.
- Rewrote `pom.xml` as the aggregator: `<packaging>pom</packaging>`, `<modules>collectb-identity, collectb-platform-api</modules>`, and a `<dependencyManagement>` block pinning `collectb-identity`'s version and the BouncyCastle version (`1.84`) so both are centrally controlled. `collectb-identity/pom.xml` and `collectb-platform-api/pom.xml` both declare the aggregator as their Maven `<parent>` and only list the dependencies each module actually needs directly (e.g. `collectb-platform-api` depends on `collectb-identity` plus web/Liquibase/Postgres/commons-logging; `spring-boot-starter-security` etc. flow to it transitively through the identity dependency). Only `collectb-platform-api` carries the `spring-boot-maven-plugin` (it's the only executable module); `collectb-identity` builds as a plain library jar.
- No Java source changes were required at all - since every class already lived under `com.example.collectb.identity.*` or `com.example.collectb`, Spring Boot's default component/entity scanning (rooted at the main class's package, `com.example.collectb`) picks up the identity module's beans/entities/repositories automatically across the module/jar boundary, with zero explicit `@ComponentScan`/`@EntityScan` configuration needed.
- Verified end-to-end: `mvnw clean package` builds all 3 reactor modules successfully (`collectb` -> `collectb-identity` -> `collectb-platform-api`, in that dependency order), producing `collectb-identity-0.0.1-SNAPSHOT.jar` (plain library) and `collectb-platform-api-0.0.1-SNAPSHOT.jar` (executable Spring Boot fat jar). Ran the new `collectb-platform-api` jar against the live `collectb` Postgres container: startup logs confirm JPA repository scanning ("Found 5 JPA repository interfaces"), Hibernate entity/persistence-unit initialization, Liquibase reporting all 19 changesets already applied with none re-run, the `platformUserDetailsService` bean wiring into the global `AuthenticationManager`, and a clean `Started CollectbApplication` with no errors - identical behavior to before the restructuring. Re-confirmed `/.well-known/openid-configuration` still resolves correctly post-split.
- Known open item carried over unchanged from the previous phase (not addressed in this restructuring pass): the Jackson `PolymorphicTypeValidator` rejection of `PlatformUserPrincipal` when `JdbcOAuth2AuthorizationService` serializes an in-progress authorization during the authorization-code-for-token exchange step - still needs a fix (custom allow-listed `JsonMapper`/mixin) before the OAuth2 token endpoint can be exercised successfully end-to-end.

## 2026-09-20 12:30 (+03:00) - Registration/login/JWT flow made real, end-to-end
- Identified the most critical remaining gap in the Identity bounded context: seed data (`insert.sql`) existed but was never wired into a Liquibase changeset, so no real user/role data ever loaded, and there was no registration/login service or HTTP surface at all - only the identity-provider-side `PlatformUserDetailsService` used internally by `DaoAuthenticationProvider`.
- **Seed data wiring**: added `005-seed-identity.xml`, a changeset that runs `insert.sql` via `<sqlFile>`, guarded by a precondition (`MARK_RAN` if `admin@example.com` already exists) so it stays idempotent across restarts; registered it in `db.changelog-master.xml`.
- **Registration/authentication services** (`collectb-identity/.../service/`): `PlatformUserRegistrationService` creates a `PlatformUser` (COLLECTOR/ACTIVE), an active LOCAL/PASSWORD `IdentityCredential` (argon2id-hashed via the injected `PasswordEncoder`), and a COLLECTOR `RoleAssignment`, validating email/displayName/password and duplicate-email in one transaction. `PlatformUserAuthenticationService` authenticates via an `AuthenticationManager`, updates `last_login_at`, and issues a signed JWT (RS256, 15 min expiry) with `user_id`/`actor_type`/`roles`/`permissions`/`auth_strength`/`mfa_required`/`scopes` claims - a simpler, separate token-issuance path from the full `/oauth2/token` endpoint, sharing the same `JWKSource`/signing key.
- **New beans in `AuthorizationServerConfig`**: `AuthenticationManager` (from `AuthenticationConfiguration`) and `JwtEncoder` (`new NimbusJwtEncoder(jwkSource)` - this Spring Security version's `OAuth2AuthorizationServerConfiguration` only exposes a static `jwtDecoder(...)` helper, not `jwtEncoder(...)`). Added the `spring-security-oauth2-jose` dependency to `collectb-identity/pom.xml` for `NimbusJwtEncoder`.
- **HTTP REST endpoints** (`collectb-identity/.../web/`): `AuthController` exposing `POST /api/v1/auth/register` (201 + `AuthResponse`) and `POST /api/v1/auth/login` (200 + `AuthResponse`, or 401 via `@ExceptionHandler(BadCredentialsException)`; `IllegalArgumentException`/`IllegalStateException` -> 400). Plain record DTOs (`RegisterRequest`, `LoginRequest`, `AuthResponse`) with no bean-validation annotations, since `spring-boot-starter-validation` isn't a dependency anywhere in the project - validation happens in the service layer instead. `defaultSecurityFilterChain` updated to `permitAll()` both endpoints and ignore CSRF for them.
- **Real persistence bug found and fixed**: the first live-DB test run failed with `DataIntegrityViolationException: not-null property references a null or transient value for entity PlatformUser.createdAt`. Root cause: `PlatformUser`, `IdentityCredential`, and `RoleAssignment` relied on DB-level `defaultValueComputed="CURRENT_TIMESTAMP"` column defaults for `createdAt`/`updatedAt`/`assignedAt`, but Hibernate validates NOT NULL constraints against the in-memory Java field *before* generating the INSERT, so it never got a chance to fall back to the DB default - every JPA-driven insert into these tables was silently impossible before this fix. Fixed by adding `@PrePersist`/`@PreUpdate` lifecycle callbacks to all three entities that explicitly set the timestamps in Java.
- **Verified against the live `collectb` Postgres container** (confirmed running via `docker compose ps`): new `PlatformUserAuthenticationFlowIT` (service-layer: register -> password credential -> COLLECTOR role assignment -> authenticate -> issue JWT -> decode and assert claims) passed; new `AuthControllerIT` (HTTP/MockMvc: register-then-login happy path, plus wrong-password -> 401) passed 2/2. Hit and fixed a Spring Boot 4.1.1-specific issue along the way: `@AutoConfigureMockMvc` moved from `org.springframework.boot.test.autoconfigure.web.servlet` to `org.springframework.boot.webmvc.test.autoconfigure` (Boot 4.x split `spring-boot-test-autoconfigure` into feature-specific modules; no new dependency needed, just the corrected import, since `spring-boot-starter-webmvc-test` already provides it).
- Full `collectb-platform-api` test suite (`CollectbApplicationTests`, `AuthControllerIT`, `PlatformUserAuthenticationFlowIT`) passed against live Postgres. Housekeeping: deleted a stray `mvn-output.txt` left over from earlier debugging.

## 2026-09-20 13:31 (+03:00) - OAuth2 authorization_code+PKCE browser flow wired to the same identity backend
- User asked to wire the hosted-login-form authorization_code+PKCE flow (`/oauth2/authorize` -> `/login` -> `/oauth2/token`) to the same `PlatformUserDetailsService` already used by the direct `/api/v1/auth/login` REST endpoint, so both paths authenticate identically and produce tokens with the same role/permission claims.
- **Explicit `AuthenticationProvider` bean**: added a `DaoAuthenticationProvider` bean in `AuthorizationServerConfig` combining `PlatformUserDetailsService` with the argon2id `PasswordEncoder`, instead of relying on Spring Boot's implicit single-`UserDetailsService`-bean auto-configuration - makes explicit that both the hosted `/login` form and the REST login endpoint share one credential-checking path.
- **Two real filter-chain bugs fixed** in `authorizationServerSecurityFilterChain` (found only by actually driving the flow, not by reading the code): (1) it had no `authorizeHttpRequests` rule at all, so an anonymous request reached the OAuth2 endpoint filters directly - which require a genuinely authenticated `Authentication`, not just an `AnonymousAuthenticationToken` - and failed with a generic `invalid_request: principal` OAuth2 error instead of triggering the `AuthenticationException` that the entry point is supposed to redirect to `/login` for; fixed by adding `.anyRequest().authenticated()`. (2) CSRF was still enforced on the AS endpoint matcher, which blocks the public PKCE client's direct POST to `/oauth2/token` (a non-browser-session client has no CSRF token to present - PKCE's `code_verifier`/`code_challenge` pairing is itself the anti-replay protection); fixed by ignoring CSRF for the authorization server's own endpoints matcher.
- **Resolved the open Jackson `PolymorphicTypeValidator` issue** flagged in the previous two log entries: `JdbcOAuth2AuthorizationService` persists the authenticated `Authentication`/principal as JSON in `oauth2_authorization`, and its default allowlist rejected both our custom `PlatformUserPrincipal` class and the JDK's internal immutable-collection runtime types (e.g. `java.util.ImmutableCollections$Set12`, returned by `Set.copyOf`/`List.copyOf` for `roleNames`/`permissionKeys`/`scopeGrants`). Fixed by: (a) adding `PlatformUserPrincipalMixin`, a Jackson mixin with an `@JsonCreator` constructor mapping to `PlatformUserPrincipal`'s `UserDetails`-overridden `getUsername()`/`getPassword()` JSON property names (`username`/`password`, not `email`/`passwordHash`); (b) building a custom `JsonMapper` in `AuthorizationServerConfig` via `SecurityJacksonModules.getModules(classLoader, BasicPolymorphicTypeValidator.builder().allowIfSubType("com.example.collectb.identity.").allowIfSubType("java.util."))`, registering the mixin on it; (c) wiring that `JsonMapper` into both `JdbcOAuth2AuthorizationService.JsonMapperOAuth2AuthorizationRowMapper` and `JsonMapperOAuth2AuthorizationParametersMapper` inside the `authorizationService` bean, replacing the defaults.
- **Verified end-to-end** with a new `Oauth2PkceAuthorizationCodeFlowIT`: registers a user via `/api/v1/auth/register`, then drives the full browser-style flow with real S256 PKCE - unauthenticated `/oauth2/authorize` redirects to `/login`; posting valid credentials to `/login` (with a CSRF token) succeeds; re-issuing `/oauth2/authorize` in the now-authenticated session redirects straight to the client's `redirect_uri` with an authorization code (consent disabled for the `collectb-web` client); exchanging the code + `code_verifier` at `/oauth2/token` returns a real access token; decoding that token confirms it carries the same `user_id`/`actor_type`/`roles` claims as the direct REST login path. Full `collectb-platform-api` suite (`CollectbApplicationTests`, `AuthControllerIT` x2, `PlatformUserAuthenticationFlowIT`, `Oauth2PkceAuthorizationCodeFlowIT`) - 5 tests total - passed against the live `collectb` Postgres container.

## 2026-09-20 14:05 (+03:00) - Logback logging added for auth diagnostics
- User reported a "Invalid credentials" login failure for `admin@example.com` with no visible trace in the console, and asked for Logback to be wired up with proper loggers so future auth issues are traceable. Also asked that every future change be summarized into this file automatically, without being asked each time - now the standing practice going forward.
- **Added `collectb-platform-api/src/main/resources/logback-spring.xml`**: no new Maven dependency needed (`spring-boot-starter-webmvc` already brings Logback transitively). Includes Spring Boot's default console/file log patterns (`org/springframework/boot/logging/logback/defaults.xml`), adds a console appender plus a rolling file appender writing to `logs/collectb.log`. Sets `com.example.collectb` to DEBUG, `org.springframework.security` to DEBUG, `org.hibernate.SQL` to WARN, and root to INFO. Hit and fixed one real Logback gotcha: `TimeBasedRollingPolicy` does not support the `%i` index token together with `maxFileSize` - switched to `SizeAndTimeBasedRollingPolicy` (20MB per file, 14 days, 200MB total cap) to fix a hard startup failure.
- **Added SLF4J logging across the login path** (never logging raw passwords or password hashes): `PlatformUserAuthenticationService` now logs a debug line on every authentication attempt (email only), a warn line on failure (exception class + message, e.g. `BadCredentialsException: Bad credentials`), an info line on success (email, userId, roles), and a debug line on JWT issuance (userId, expiry). `PlatformUserDetailsService` now logs a warn when no `platform_user` row is found for an email, a warn when no active `PASSWORD` credential exists for an otherwise-valid user, and a debug line on successful resolution (userId, roles, assignment count). `AuthController` now logs a warn in both `@ExceptionHandler` methods (bad credentials -> 401, bad request -> 400) so HTTP-layer rejections are always visible, not silent.
- **Verified live against the running app** (packaged jar, live `collectb` Postgres container): a correct login (`admin@example.com` / `Abc123`) produces a full debug trace - `Authenticating user email=...` -> `loadUserByUsername: resolved ... roles=[PLATFORM_ADMIN] assignments=1` -> `Authenticated user` -> `Issued JWT ...`. A genuine wrong-password attempt now produces a clear trace ending in `WARN ... PlatformUserAuthenticationService : Authentication failed for email=admin@example.com: BadCredentialsException: Bad credentials` followed by `WARN ... AuthController : Login rejected: Bad credentials`, confirming the new logging correctly distinguishes and surfaces bad-credential failures.
- **Root cause note**: with the exact seeded credentials `admin@example.com` / `Abc123`, login succeeds cleanly end-to-end in this environment - the originally reported failure was not reproduced with those values. Two ad-hoc PowerShell/`curl.exe` test attempts with fragile quoting produced malformed JSON bodies server-side (`HttpMessageNotReadableException`), which is a client/test-harness artifact, not an application bug - worth remembering as a false lead when re-testing manually from PowerShell.
- Rebuilt `collectb-identity`, repackaged `collectb-platform-api`, and re-ran the full test suite (`mvnw -pl collectb-platform-api -am test`) - green, no regressions from the added logging.

## 2026-09-20 14:15 (+03:00) - Brand/Catalog domain started; Bearer-token resource-server auth wired in
- User confirmed Identity is functionally proven end-to-end and asked to move on to the Brand/Catalog domain. The `brand`/`collection`/`media_asset`/`collectible_template` Liquibase schema (`002-brand-catalog.xml`) already existed from an earlier design pass, but had no Java code; started with the smallest vertical slice - Brand - since everything else in the catalog depends on it.
- **New `collectb-catalog` Maven module** (own bounded context, per the design doc's "modular monolith, one module per bounded context" architecture), added to the root `pom.xml` reactor/dependency management and as a dependency of `collectb-platform-api`. Deliberately has **no compile-time dependency on `collectb-identity`**: authorization is done purely against `GrantedAuthority`/JWT-claim data already present on the request's `Authentication`, keeping the two bounded contexts decoupled.
- **`Brand` JPA entity + `BrandRepository`** mapping the existing `brand` table (brandCode/name uniqueness, `license_status` lifecycle modeled as a new `BrandLicenseStatus` enum: `DRAFT/ACTIVE/SUSPENDED/TERMINATED`), following the same "plain UUID foreign keys, no cross-entity JPA associations" convention used throughout `collectb-identity`.
- **`BrandService.createBrand`** is `@PreAuthorize("hasAuthority('PLATFORM_BRAND:MANAGE')")` - only `PLATFORM_ADMIN` holds that permission per the seeded role/permission catalog. The acting user id is resolved from the JWT's `user_id` claim (present on tokens from both the direct REST login and the OAuth2/PKCE flow), not from a `collectb-identity` class, preserving the module boundary. `listBrands`/`getBrand` are read operations; unknown ids raise a new `BrandNotFoundException` mapped to 404.
- **`BrandController`**: `POST /api/v1/brands` (create, privileged), `GET /api/v1/brands` and `GET /api/v1/brands/{id}` (public catalog directory - no login required to browse, matching a typical storefront browsing experience).
- **Closed a real gap found while wiring this up**: `AuthorizationServerConfig#defaultSecurityFilterChain` had no `oauth2ResourceServer(...)` configuration at all - it only supported session-based `formLogin`, meaning Bearer JWTs issued by `/api/v1/auth/login` or the PKCE flow were never actually validated/authorized for any other API endpoint. Fixed by: (a) adding `http.oauth2ResourceServer(oauth2 -> oauth2.jwt(...))`; (b) a new `JwtAuthoritiesConverter` mapping a validated JWT's `roles`/`permissions` claims to `GrantedAuthority`s exactly like `PlatformUserPrincipal.getAuthorities()` does (`ROLE_`-prefixed role names + raw permission keys), so `@PreAuthorize` checks behave identically whether the caller used a session or a Bearer token; (c) `@EnableMethodSecurity` on `AuthorizationServerConfig` so `@PreAuthorize` is actually evaluated; (d) `GET /api/v1/brands/**` explicitly `permitAll()`, all other endpoints still `anyRequest().authenticated()`.
- **New `BrandControllerIT`**: logs in as the seeded `admin@example.com` (PLATFORM_ADMIN) and creates a brand with a Bearer token (asserts 201 + `DRAFT` license status), lists/gets it back over the public GET endpoints; registers a plain COLLECTOR account and asserts brand creation is rejected 403 for it; asserts `GET` on an unknown brand id returns 404. Full suite (`CollectbApplicationTests`, `AuthControllerIT` x2, `PlatformUserAuthenticationFlowIT`, `Oauth2PkceAuthorizationCodeFlowIT`, `BrandControllerIT` x3) - 8 tests total - passed against the live `collectb` Postgres container.

## 2026-09-20 14:45 (+03:00) - Server-rendered admin dashboard: manage brands + brand user access
- User asked for an administrator dashboard (accessible to `PLATFORM_ADMIN` holding `PLATFORM_IDENTITY:MANAGE`/`PLATFORM_BRAND:MANAGE`) to create/manage brands and brand users, and chose to have an actual server-rendered UI built now (not just REST APIs).
- **Architecture decision**: "manage brands" (collectb-catalog's `Brand`) and "manage brand users" (collectb-identity's `role_assignment`, scoped `BRAND`/`brand_id`) are two different bounded-context concerns. Rather than creating a new module or making the two modules depend on each other, the composition layer (the dashboard itself) was placed in **`collectb-platform-api`** - the one module that already assembles both `collectb-identity` and `collectb-catalog` per its own module-boundary design, so it is the natural home for any view/controller that needs both. Neither `collectb-catalog` nor `collectb-identity` gained a new dependency on the other.
- **`collectb-identity` additions** (the "brand users" half): `RoleAssignmentRepository`/`RoleRepository` gained scope/type-based finder methods; new `RoleAssignmentAdminService` (all mutating methods `@PreAuthorize("hasAuthority('PLATFORM_IDENTITY:MANAGE')")`) to grant a role to a user email in an arbitrary `(scopeType, scopeId)` pair, list active assignments for a scope as a joined `ScopedRoleAssignmentView` read model (email/display name/role name, not raw entities), and revoke (sets `status=REVOKED`, no hard delete - preserves the audit trail). Deliberately scope-agnostic (works for any future scope type, not just BRAND).
- **`collectb-catalog` change**: `BrandService.createBrand` split into an `Authentication`-based overload (used by the JSON `BrandController`, resolves the acting user id from the JWT `user_id` claim) and a new `UUID actingUserId` overload (used by the admin dashboard, which resolves the id itself from the session's `PlatformUserPrincipal` since - unlike the catalog module - the platform-api composition layer is allowed to depend on `collectb-identity` directly). Both overloads still enforce `@PreAuthorize("hasAuthority('PLATFORM_BRAND:MANAGE')")` since each is invoked as a distinct proxied bean method, not a same-class self-invocation.
- **`collectb-platform-api` additions**: added `spring-boot-starter-thymeleaf`; new `AdminBrandController` (`com.example.collectb.admin.web`) serving `GET/POST /admin/brands` (list + create) and `GET /admin/brands/{brandId}` + `POST /admin/brands/{brandId}/users` (grant) + `POST /admin/brands/{brandId}/users/{assignmentId}/revoke` (revoke); two plain Thymeleaf templates (`templates/admin/brands.html`, `templates/admin/brand-detail.html`) with inline CSS, flash-attribute success/error messages, and manually-embedded CSRF hidden fields (`${_csrf.parameterName}`/`${_csrf.token}`, which Thymeleaf resolves from the request attribute Spring Security's `CsrfFilter` already sets - no `thymeleaf-extras-springsecurity6` dependency needed).
- **Security**: `AuthorizationServerConfig#defaultSecurityFilterChain` gained `.requestMatchers("/admin/**").hasAnyAuthority("PLATFORM_BRAND:MANAGE", "PLATFORM_IDENTITY:MANAGE")` as a coarse "may reach the dashboard" gate; the specific permission for each action is still independently re-checked by the underlying services' own `@PreAuthorize` rules.
- **New `AdminBrandControllerIT`**: logs in as `admin@example.com` via the hosted `/login` form (session-based, not Bearer), creates a brand through the dashboard, grants `BRAND_VIEWER` to the seeded `Satoshi@example.com` user, and asserts the brand-detail page reflects the new grant. Full suite (previous 8 tests + `AdminBrandControllerIT`) - 9 tests total - passed against the live `collectb` Postgres container.

## 2026-09-20 14:52 (+03:00) - Admin dashboard UI polish: htmx + Pico.css
- User asked what UI technology to recommend for the dashboard; agreed to layer **htmx** + **Pico.css** (both via CDN `<script>`/`<link>` tags) on top of the existing Thymeleaf templates rather than building a separate SPA - keeps the server-rendered/session-based security model unchanged, no new build tooling or frontend deployment.
- `templates/admin/brands.html` and `templates/admin/brand-detail.html`: replaced hand-rolled inline CSS with Pico.css classless styling (`<main class="container">`); wrapped the swappable regions in `<div th:fragment="content" id="brands-content">` / `id="users-content"`; the create-brand form, grant-access form, and each row's revoke form now carry `hx-post`/`hx-target="#...-content"`/`hx-swap="outerHTML"` attributes (built via `th:attr` so the URL is still Thymeleaf-templated) so submitting them swaps in just the updated table + flash message instead of a full page reload; forms reset themselves via `hx-on::after-request` on success; revoke also gets `hx-confirm`.
- `AdminBrandController`: each `@PostMapping` handler now detects the `HX-Request` header (added by htmx automatically) via `@RequestHeader(value = "HX-Request", required = false)`. When present, it re-populates the model and returns the Thymeleaf fragment view name (`"admin/brands :: content"` / `"admin/brand-detail :: content"`) directly instead of issuing a redirect with flash attributes; when absent (e.g. JS disabled, or a non-browser client), the original redirect+flash-attribute flow is preserved unchanged - the dashboard still fully works without JavaScript.
- No new Maven dependencies were needed (htmx/Pico.css are loaded from CDN, not bundled).
- Re-ran the full suite (`CollectbApplicationTests`, `AuthControllerIT` x2, `PlatformUserAuthenticationFlowIT`, `Oauth2PkceAuthorizationCodeFlowIT`, `BrandControllerIT` x3, `AdminBrandControllerIT`) - 9 tests total - all passed unchanged (MockMvc doesn't send `HX-Request`, so `AdminBrandControllerIT` continues to exercise the classic redirect flow; the htmx path is additive and not yet covered by an automated test - manual browser verification or a follow-up test with the header set is recommended before relying on it further).
## 2026-09-20 16:21 (+03:00) - Brand-scoped self-service authorization; new Brand Portal REST API
- User asked to build "an administrator dashboard... accessible for PLATFORM_ADMIN" then, separately, to let a brand's own BRAND_ADMIN self-manage their brand and its users - surfacing a real gap: only PLATFORM_ADMIN (via PLATFORM_IDENTITY:MANAGE/PLATFORM_BRAND:MANAGE) could manage brands/users; a brand's own BRAND_ADMIN had no self-service path at all.
- **New BrandScopeAuthorizationService** (collectb-identity, bean name randScopeAuthorizationService): hasBrandRole(Authentication, UUID brandId, String... roleNames) checks either the JWT scopes claim (Bearer-token callers) or the session PlatformUserPrincipal.getScopeGrants() (form-login callers) for a BRAND-scoped role match. Referenced via SpEL (@brandScopeAuthorizationService.hasBrandRole(...)) so @PreAuthorize expressions in other modules can use it without any compile-time dependency between modules - SpEL resolves bean names at runtime against the shared ApplicationContext.
- **RoleAssignmentAdminService** extended with brand-scoped self-service overloads (listAssignmentViewsForBrand, listAssignableBrandRoleNames, ssignBrandRole, 
evokeBrandAssignment, listMyBrandAccess), refactored shared logic into private helpers to avoid duplicating the existing platform-admin-only methods (left untouched, still used by AdminBrandController). Guards added: ssignBrandRole only allows granting roles whose 
oleType=="BRAND" (a brand admin can never self-grant a platform-wide role); 
evokeBrandAssignment verifies the target assignment's scopeType/scopeId actually match the calling brand before revoking (prevents cross-brand revocation by guessing assignment ids).
- **New collectb-platform-api package randportal.web**: BrandPortalController exposes GET /api/v1/me/brands (brands the caller holds any BRAND-scoped role on), GET/POST /api/v1/brands/{brandId}/users, GET /api/v1/brands/{brandId}/users/assignable-roles, POST /api/v1/brands/{brandId}/users/{assignmentId}/revoke - each mutating/self-scoped endpoint @PreAuthorize'd with hasAuthority('PLATFORM_IDENTITY:MANAGE') or @brandScopeAuthorizationService.hasBrandRole(authentication, #brandId, 'BRAND_ADMIN'), composing BrandService (catalog) + RoleAssignmentAdminService (identity) - the natural home since collectb-platform-api already depends on both bounded contexts.
- **Real bug found and fixed**: PlatformUserAuthenticationService.issueJwt (the direct REST /api/v1/auth/login path) had a hardcoded .claim("scopes", Set.of()) - always empty - unlike the OAuth2/PKCE flow's JwtClaimsCustomizerConfig, which correctly populated real scope grants. This silently broke brand-scoped authorization for any token issued via direct login. Fixed by mirroring the same claim shape (List<Map<String,Object>> with 
ole/scope_type/scope_id keys) from principal.getScopeGrants().
- **Seed-data gap found and defended against**: insert.sql grants Satoshi@example.com a BRAND_ADMIN assignment scoped to a placeholder brand id that doesn't correspond to any real rand row (no brands are seeded). BrandPortalController.myBrands() now uses Stream.mapMulti to log-and-skip any grant whose brand no longer resolves, instead of failing the whole "my brands" list with a BrandNotFoundException.
- **New BrandPortalControllerIT** (2 tests): a brand-admin can list/grant/revoke access on their own brand and gets 403 on other brands; a plain collector sees an empty "my brands" list and gets 403 attempting to view any brand's users. Full suite (11 tests total) passed against the live collectb Postgres container.

## 2026-09-20 16:21 (+03:00) - New Angular + PrimeNG + AG Grid "Brand Portal" SPA scaffolded and verified running
- User asked to build a brand-side self-service portal using Angular + PrimeNG + AG Grid, confirmed scope (brand info + brand-user management, matching the new backend above), auth approach (reuse the existing OAuth2 Authorization Code + PKCE flow), and hosting (new top-level collectb-brand-portal/ folder, 
g serve + dev proxy for now, dist/ copied into platform-api static resources for a later production step).
- **New top-level project** collectb-brand-portal/ (Angular 22.1.7, standalone components, SCSS) with primeng, @primeuix/themes (Aura preset), primeicons, g-grid-community/g-grid-angular (v36, requires explicit ModuleRegistry.registerModules([AllCommunityModule])), and ngular-oauth2-oidc for the PKCE flow.
- **core/auth.service.ts**: wraps OAuthService with a PKCE AuthConfig for the pre-existing seeded public client collectb-web (no secret). Deliberately uses **relative** endpoint URLs (/oauth2/authorize, /oauth2/token) rather than OIDC-discovery-resolved absolute URLs, so both the full-page authorize redirect and the background token-exchange XHR transparently go through the dev-server proxy to the backend - avoiding any CORS configuration. oidc: false since the portal only needs a plain Bearer access token, not an id_token.
- **core/auth.guard.ts** (functional CanActivateFn) and **core/auth.interceptor.ts** (functional HttpInterceptorFn, attaches the Bearer token only to /api/** requests) added; pp.config.ts wires provideAppInitializer to await AuthService.init() (completing any pending code-flow redirect) before the router activates its first route, so the guard always sees accurate login state.
- **Real bug found and fixed before first runtime use**: ngular-oauth2-oidc's OAuthService is not implicitly providable - it requires either provideOAuthClient() or the legacy OAuthModule.forRoot(). Neither was present; this would have thrown NG0201: No provider found for OAuthService the moment the app tried to render (caught by the unit test suite, which failed with exactly that error, before it could surface as a runtime crash). Fixed by adding provideOAuthClient() to pp.config.ts (and the test module in pp.spec.ts).
- **Feature screens**: eatures/my-brands/* (AG Grid list from GET /api/v1/me/brands, click-through to brand detail); eatures/brand-detail/* (brand info card, AG Grid of brand users with a custom ICellRendererAngularComp (RevokeCellRenderer) wiring a per-row Revoke button back to the component, a PrimeNG grant-access form calling POST /api/v1/brands/{id}/users); eatures/callback/* (finishes the code-flow exchange, then navigates to /my-brands).
- **Dev-server proxy**: new proxy.conf.json forwards /api, /oauth2, /login, /logout, /.well-known to http://localhost:8080; ngular.json's serve target now pins host: 127.0.0.1, port: 3000 (must match exactly - the seeded collectb-web client's redirect_uri is http://127.0.0.1:3000/callback, and 127.0.0.1 vs localhost are different OAuth2 origins).
- **Verified**: 
pm run build (production) and 
pm test (unit tests, after the provideOAuthClient() fix) both pass cleanly. Started the real backend (collectb-platform-api, against the live collectb Postgres container) and 
g serve together; confirmed via direct HTTP calls that the dev-server proxy correctly forwards to the backend's /oauth2/authorize endpoint (302 redirect into the login flow, as expected for an unauthenticated request) - infrastructure is wired correctly end-to-end. Full interactive browser login (redirect -> credentials -> callback -> my-brands -> brand-detail grant/revoke) has not yet been manually clicked through and is the recommended next verification step.

## 2026-09-20 16:56 (+03:00) - Fixed non-functional "Log out" button in the Brand Portal
- User reported the portal's "Log out" button had no visible effect.
- **Root cause (two layered issues)**: (1) AuthService.logout() only cleared the SPA's local OAuth2 tokens via oauthService.logOut() - it never terminated the backend's browser session (the JSESSIONID cookie created during the /login form step of the PKCE flow). So even after "logging out" locally, the still-live session let the backend silently re-authenticate on the very next /oauth2/authorize redirect, making logout look like a no-op. (2) Even after clearing local state, the click handler never forced Angular's route guard to re-run (guards only execute on navigation, and the user was typically already sitting on a guarded route), so the UI didn't visibly change either.
- **Backend fix** (AuthorizationServerConfig#defaultSecurityFilterChain): added an explicit http.logout(...) configuration accepting a plain GET /logout (via PathPatternRequestMatcher, matching Spring Security 7's replacement for the removed AntPathRequestMatcher) instead of the default POST-only logout endpoint. GET is a safe HTTP method, so Spring Security's CsrfFilter never required a token for it anyway - this lets the Angular SPA end the session with a simple HttpClient.get('/logout') call, without needing to obtain/attach a CSRF token (which it has no straightforward way to do). Uses the built-in HttpStatusReturningLogoutSuccessHandler (204 No Content) rather than a redirect, since the caller is an XHR, not a browser navigation.
- **Frontend fix** (AuthService.logout()): now sync - clears local tokens via oauthService.logOut(), then calls the new GET /logout endpoint (through the dev-proxy, same-origin so the session cookie is sent automatically) to actually end the backend session, then updates isLoggedIn. App.logout() (the button's click handler) now does a full window.location.href navigation back to /my-brands afterward - a hard reload rather than Router.navigateByUrl, since Angular's default same-URL navigation would otherwise no-op if the user was already on that route, leaving stale authenticated content visible.
- **CORRECTION (see 2026-09-20 17:20 entry below): this fix did not actually work** - `GET /logout` was silently intercepted by Spring Security's `DefaultLogoutPageGeneratingFilter`, which returned its own "Confirm Log Out?" HTML page instead of invoking our custom `LogoutFilter`/handler, so the session was never invalidated.
- Rebuilt collectb-identity/collectb-platform-api and re-ran the full IT suite (11 tests) against the live Postgres container - all green. Rebuilt and re-tested the Angular app (
pm run build, 
pm test) - both pass. Restarted both the backend and the 
g serve dev server with the fixes applied.

## 2026-09-20 17:05 (+03:00) - Seeded a password credential for Satoshi@example.com
- User wanted to log in as the seeded brand-admin user Satoshi@example.com to test the Brand Portal, but discovered (via insert.sql) that only dmin@example.com had ever been given a PASSWORD credential - Satoshi had a BRAND_ADMIN role_assignment but no way to actually authenticate.
- **New Liquibase changeset**  06-seed-satoshi-password-credential.xml (added to db.changelog-master.xml): inserts a PASSWORD identity_credential row for Satoshi, guarded by a precondition (MARK_RAN if a PASSWORD credential already exists for that email) so it only runs once and is safe to leave in the changelog permanently. Chose password Abc123 (same as admin's, for consistency across seed accounts) hashed with the exact same argon2id parameters (Argon2PasswordEncoder(16, 32, 2, 65536, 3)) as PasswordEncoderConfig uses - generated by compiling a small throwaway HashGen.java against the collectb-identity module's own classpath (via mvn dependency:build-classpath) so the hash format is byte-for-byte compatible with what the running app already verifies against.
- Restarted the backend; Liquibase applied the new changeset automatically (Rows affected: 1). Verified POST /api/v1/auth/login with Satoshi@example.com / Abc123 now returns 200 with a valid token.

## 2026-09-20 17:20 (+03:00) - Found and fixed the REAL cause of the non-functional "Log out" button

- User reported logout still didn't work: it called GET /logout but then silently logged them back in without credentials on the next visit.
- **Root cause #1 (config)**: Spring Security auto-registers a `DefaultLogoutPageGeneratingFilter` whenever form login is used with no custom login page - this filter has its own hardcoded GET /logout matcher and runs *after* our custom `LogoutFilter` in the chain, but our `LogoutFilter` was never actually matching the request, so control fell through to it and it returned a "Confirm Log Out?" HTML confirmation page (200 OK) instead of a 204 - the session was never invalidated, so the browser's live JSESSIONID let the subsequent /oauth2/authorize silently reissue a fresh code with no login prompt.
- **Root cause #2 (the real bug, once #1 was traced further)**: the backend process serving requests was running `collectb-platform-api` via a standalone `mvnw spring-boot:run` invocked directly inside that module's directory. Maven resolves the `collectb-identity` dependency in that mode from the **local `~/.m2` repository**, not from the sibling module's freshly-compiled `target/classes` - and an earlier `mvn install` in this session had installed a stale pre-logout-fix jar. So every restart of the backend after editing `AuthorizationServerConfig.java` kept running the *old* logout code, no matter how many times the config was edited/recompiled via `mvn test`.
- **Fix**: ran `mvnw -pl collectb-identity,collectb-catalog -am install -DskipTests` to reinstall both library modules' current source into the local repo, then restarted `collectb-platform-api` via `spring-boot:run` again so it picked up the real jar.
- **Verified end-to-end** with a scripted PowerShell session-cookie test: logged in via the real `/login` form (extracting the CSRF token), called `GET /logout` (got 204, confirmed no HTML body), then re-issued `/oauth2/authorize` with the same session cookie - it now correctly returns 401 Unauthorized instead of silently succeeding, proving the session is genuinely invalidated.
- Re-ran the full IT suite (11 tests) against the live Postgres container - all green, no regressions.
- **Lesson learned**: when using a Maven reactor project, running `spring-boot:run` from inside a leaf module's own directory resolves sibling-module dependencies from `~/.m2`, not from the reactor's in-memory build - always re-`install` (or invoke `spring-boot:run` from the reactor root with `-pl <module> -am`) after changing code in a dependency module, otherwise stale jars are silently used with no compile error to signal it.

## 2026-09-21 00:14 (+03:00) - Added a "My Profile" icon/panel to the Brand Portal's top bar

- User wanted a way to see their own user info (email, roles, permissions) from a profile icon in the top-right corner.
- **Backend** (`BrandPortalController`): new `GET /api/v1/me` endpoint, returning a `MeResponse` (userId, email, displayName, actorType, roles, permissions). Resolves the acting user's ID the same way as the existing brand-scoped endpoints (`RoleAssignmentAdminService.resolveActingUserId`, now `public` so this controller can reuse it), handling both the browser-session (`PlatformUserPrincipal`) and Bearer-token (`JwtAuthenticationToken`) auth flows identically. Looks up `platform_user` fresh from the DB for email/display name (so it's always current, not a stale JWT snapshot), but derives roles/permissions from the live `Authentication`'s granted authorities - filtering out the `ROLE_`-prefixed role authorities into a separate `roles` list, and filtering permission keys to only those containing `:` (e.g. `BRAND_COLLECTION:WRITE`) so internal auth-strength markers like `FACTOR_PASSWORD`/`FACTOR_BEARER` don't leak into the profile's permissions list.
- **Frontend**: added `Me` model + `BrandPortalApiService.getMe()`. `App` component now has a profile icon button (`pi pi-user`) in the top bar; clicking it lazily fetches `/api/v1/me` (once) and toggles a small floating panel showing display name, email, actor type, roles, and permissions. Closes on any outside click via a `@HostListener('document:click')` checking `event.target.closest('.profile')`.
- Verified via curl with a real Bearer token for `Satoshi@example.com`: returns userId/email/displayName/actorType=BRAND_USER, roles=[BRAND_VIEWER, BRAND_ADMIN], permissions=[BRAND_COLLECTION:WRITE, BRAND_TEMPLATE:APPROVE, BRAND_COLLECTION:READ] (no FACTOR_* noise). `npm run build`/`npm test` both pass. Rebuilt and restarted the backend.

## 2026-09-21 00:46 (+03:00) - Built the Platform-Admin dashboard as a role-gated section of the Brand Portal

- User asked to "build the actual admin dashboard UI next with a role-gated section within the same app", following an earlier discussion about how a brand's `license_status` gets approved from `DRAFT`.
- **Backend**:
  - `BrandService.updateLicenseStatus(UUID, BrandLicenseStatus)` (new) - transitions a brand's license lifecycle (`DRAFT -> ACTIVE`, etc.), guarded by `PLATFORM_BRAND:MANAGE`. This is the actual "approve a brand" operation.
  - `AdminBrandApiController` (new, `/api/v1/admin/brands/**`) - a JSON REST sibling to the pre-existing server-rendered `AdminBrandController` (Thymeleaf/htmx at `/admin/brands`), for the Angular admin UI. Exposes list/create/get brands, PATCH license-status, and list/grant/revoke a brand's users - all calling only the platform-admin-only service methods (never the brand-scoped `BRAND_ADMIN`-permitting variants), so it's unreachable by a brand-scoped user regardless of how the underlying services evolve.
  - Gated `/api/v1/admin/**` behind the same `PLATFORM_BRAND:MANAGE`/`PLATFORM_IDENTITY:MANAGE` authority check as `/admin/**` in `AuthorizationServerConfig`.
  - **Bug found and fixed during manual verification**: `BrandService.createBrand(request, Authentication)`'s own user-id resolution only correctly handled Bearer-token requests (`JwtAuthenticationToken`); for session-based auth (`UsernamePasswordAuthenticationToken`, what the browser/admin UI uses) it tried to `UUID.fromString(authentication.getName())`, which is the user's *email*, not a UUID, and threw `IllegalArgumentException: Invalid UUID string`. Fixed by having `AdminBrandApiController.createBrand` resolve the acting user id via `RoleAssignmentAdminService.resolveActingUserId(authentication)` (already correctly handles both session and Bearer flows) and calling the existing `BrandService.createBrand(request, UUID)` overload directly.
- **Frontend** (new role-gated `admin/` route tree, all Angular, PrimeNG + AG Grid, consistent with the rest of the portal):
  - `core/current-user.service.ts` (new) - caches `GET /api/v1/me` for the session (a signal), exposing `ensureLoaded()` and `isPlatformAdmin()` (checks for `PLATFORM_BRAND:MANAGE`/`PLATFORM_IDENTITY:MANAGE` in permissions). Replaces the ad-hoc `me` signal that used to live directly in `App`.
  - `core/admin-api.service.ts` (new) - typed client for all `/api/v1/admin/brands/**` endpoints.
  - `core/admin.guard.ts` (new) - a `CanActivateFn` requiring a valid access token and `isPlatformAdmin()`; redirects non-admins to `/my-brands` instead of bouncing them through login.
  - `app.routes.ts` - two new routes, `admin/brands` (list + create) and `admin/brands/:brandId` (detail), both gated by `[authGuard, adminGuard]`.
  - `features/admin/admin-brands/` (new) - AG Grid list of every brand on the platform + a create-brand form; row click navigates to the detail screen.
  - `features/admin/admin-brand-detail/` (new) - brand info, a license-status dropdown + "Update status" button (the brand-approval UI), and the same manage-any-brand's-users grid/grant-form/revoke-button pattern as the existing brand-scoped `brand-detail` screen (reusing its generic `RevokeCellRenderer`), but pointed at the admin API's un-scoped endpoints.
  - `app.ts`/`app.html` refactored to use `CurrentUserService` instead of a local signal, and added an "Admin" nav link in the top bar, visible only when `isPlatformAdmin()` is true. The profile is eagerly (silently) loaded on app init when already logged in, so the nav link is correct on first paint.
- **Verified end-to-end**: rebuilt/reinstalled all three Maven modules, re-ran the full IT suite (7 tests: `CollectbApplicationTests`, `AuthControllerIT`, `PlatformUserAuthenticationFlowIT`, `Oauth2PkceAuthorizationCodeFlowIT`, `BrandControllerIT`, `AdminBrandControllerIT`, `BrandPortalControllerIT`) twice (before and after the `createBrand` fix) - all green both times. Restarted the backend and, via a scripted PowerShell session-cookie test (login as `admin@example.com` through the real `/login` form, fetching a CSRF token from an authenticated page for the JSON POST/PATCH calls), confirmed the full admin flow live: `POST /api/v1/admin/brands` (201, `DRAFT`), `PATCH .../license-status` (200, `DRAFT -> ACTIVE`), `POST .../users` granting `Satoshi@example.com` as `BRAND_VIEWER` (201) - then cleaned up the test brand/assignment from the DB. `npm run build` and `npm test` both pass on the frontend; `ng serve` picked up all new routes/components live with a clean rebuild (no compile errors).

--User Added Shiris@*** with password: BhXCvRBwuCFtpU4flBcawdF_

## 2026-10-03 19:35 (+03:00) - Roles/Role-permissions tabs, user Add/Edit, token-refresh + auto-redirect-to-login, Permissions CRUD, unified AG Grid UX

- User asked why scope_type is needed in ole_assignment (explained only, no code change): it disambiguates what scope_id points to (BRAND/PLATFORM/COLLECTOR/etc.), is consumed by BrandScopeAuthorizationService and the JWT claims, and replaces a separate rand_user table.
- **Roles tab** (PLATFORM_ADMIN + BRAND_EDITOR): RolePermissionRepository, RolePermissionAdminService.listRoles/listPermissions/listPermissionIdsForRole/grantPermission/revokePermission (`@PreAuthorize`-guarded), RolesController (/api/v1/roles). Frontend: oles.guard.ts, oles-api.service.ts, eatures/roles (read-only AG Grid), eatures/role-permissions (role picker + permission checkbox table), wired into routes/nav.
- **Add/Edit user**: RoleAssignmentAdminService.createUser (generates a random temp password, creates PlatformUser ACTIVE + IdentityCredential LOCAL/PASSWORD, returns it once) and updateUser (display name/actor type/account status). New POST /api/v1/users/accounts, PUT /api/v1/users/{userId}. Frontend: users.ts/.html got an "Add user" dialog (shows the one-time temp password) and an "Edit" mode in the per-user detail dialog, gated by isPlatformAdmin().
- **Session/token-expiry UX fix**: root cause was the Angular app (OAuth2 Authorization Code + PKCE via ngular-oauth2-oidc) never using its 30-day refresh token (15-min access token), so users silently "disconnected" after 15 minutes while the tab stayed open. Fixed in uth.service.ts: added 	imeoutFactor: 0.75 and called oauthService.setupAutomaticSilentRefresh(), keeping isLoggedIn in sync via oauthService.events. Then, per user request, added auto-redirect-to-login: on silent_refresh_error/	oken_refresh_error the service now calls 	his.login(); uth.interceptor.ts also catches any 401 from /api/ calls and redirects to login as a reactive safety net.
- **Permissions CRUD** (PLATFORM_ADMIN only, PLATFORM_IDENTITY:MANAGE): added PermissionRepository.findByPermissionKey, RolePermissionRepository.existsByPermissionId, and RolePermissionAdminService.createPermission/updatePermission/deletePermission - blocks renaming or deleting the PLATFORM_IDENTITY:MANAGE permission (would lock out all admins) and blocks deleting any permission still referenced by ole_permission (must be revoked from roles first, no cascade). New endpoints POST/PUT/DELETE /api/v1/roles/permissions(/{permissionId}). Frontend: new eatures/permissions screen (full CRUD table + add/edit dialog), reusing olePermissionsGuard/canManageRolePermissions().
- **Unified grid UX**: user wanted Permissions and Role permissions to look like the Roles screen (AG Grid, not plain HTML tables). Added core/description-cell-renderer.ts (shared AG Grid cell renderer: shows a small pi-info-circle icon with a PrimeNG pTooltip on hover instead of raw description text, keeping rows compact) and eatures/permissions/permission-actions-cell-renderer.ts (Edit/Delete buttons, same pattern as the existing RevokeCellRenderer/ViewDetailsCellRenderer). Rewrote permissions.ts/.html to use AgGridAngular with columns permissionKey/resourceType/action/description(icon)/actions. Role-permissions screen conversion to the same AG Grid pattern (checkbox-toggle cell renderer) was in progress when this entry was written - verify it was completed before relying on it.
- Verified via mvnw -q -o compile -DskipTests and 
g build after each backend/frontend change in this session; no live browser smoke test was performed for the newest AG Grid conversion yet.
## 2026-10-03 19:40 (+03:00) - Finished the Permissions / Role permissions AG Grid conversion (fixed NG8002 build error)

- The previous entry's AG Grid conversion left permissions.html and ole-permissions.html still using the old plain <table> markup (including a [pTooltip] binding on a bare <i> with no TooltipModule imported in that component) while permissions.ts had already been switched to AG Grid columns - caused NG8002: Can't bind to 'pTooltip' since it isn't a known property of 'i'.
- Rewrote permissions.html to render <ag-grid-angular [rowData]="permissions()" [columnDefs]="columnDefs" [defaultColDef]="defaultColDef"> instead of the manual table, matching the Roles screen's grid markup exactly.
- Converted ole-permissions.ts/.html the same way: new PermissionRow = Permission & { granted: boolean }, a ows signal rebuilt via uildRows() whenever the selected role, its granted-permission-id set, or a toggle changes (AG Grid needs a fresh array reference to re-render the checkbox cell's state - mutating the Set alone wasn't enough). New eatures/role-permissions/grant-checkbox-cell-renderer.ts (GrantCheckboxCellRenderer, ICellRendererAngularComp) renders the grant/revoke checkbox and calls back into the component's 	oggle() on change, replacing the raw <input type="checkbox"> in a manual table row.
- Both screens now reuse core/description-cell-renderer.ts (the shared info-icon + pTooltip AG Grid cell renderer added in the previous entry) for the description column, and the same defaultColDef/egisterAgGridDarkTheme() as every other grid in the portal (Roles, Users, My Brands, etc.) - so all three screens (Roles, Permissions, Role permissions) now look and behave identically (sortable/resizable/filterable columns, same row height/theme).
- Verified via 
g build - compiles cleanly, no NG8002 or other errors; new chunk sizes: permissions 7.38 kB, ole-permissions 4.37 kB. No live browser smoke test performed yet for either grid's interactive behavior (edit/delete buttons, checkbox toggle).
## 2026-10-03 20:30 (+03:00) - Renamed brand permission keys to drop the redundant BRAND_ prefix, split them into proper CRUD actions

- User recommended dropping BRAND_ from the permission resource name since the brand context is already carried by ole_assignment.scope_type/scope_id (BRAND/<brandId>) - the permission key itself should only describe *what*, never *where*. Requested exact new set: COLLECTION:READ/CREATE/UPDATE/DELETE/SUBMIT_FOR_REVIEW and TEMPLATE:READ/CREATE/UPDATE/APPROVE.
- Confirmed via repo-wide search that no controller/service yet enforces the old BRAND_COLLECTION:*/BRAND_TEMPLATE:APPROVE keys (no Collection/Template entities or endpoints exist yet) - this was purely permission-catalog seed data, so the change was contained to the DB seed + a few Javadoc examples.
- Left insert.sql (changeset 005) untouched (editing an already-applied Liquibase changeset would break checksum validation on any DB that already ran it). Instead added new changeset **007-rename-brand-permissions.xml** (registered in db.changelog-master.xml), guarded by a precondition (MARK_RAN if BRAND_COLLECTION:READ no longer exists) that: deletes the old ole_permission rows, deletes the 3 old permission rows, inserts the 9 new ones, then re-grants them by role at matching granularity - BRAND_VIEWER gets COLLECTION:READ/TEMPLATE:READ only; BRAND_EDITOR gets everything except COLLECTION:DELETE/TEMPLATE:APPROVE; BRAND_ADMIN keeps all 9 including the privileged delete/approve actions.
- Updated Javadoc examples referencing the old key format to the new one: Permission.java (also clarified the resource name deliberately omits brand/scope), PlatformUserPrincipal.java, BrandPortalController.java. Updated the Permissions screen's Add dialog placeholders (COLLECTION:UPDATE / COLLECTION) in permissions.html.
- Verified via mvnw -q -o compile -DskipTests (all three backend modules) and 
g build - both clean.
## 2026-10-03 20:40 (+03:00) - Seeded a default Pokemon brand

- User asked to add a default brand named Pokemon to insert.sql.
- Left insert.sql (changeset 005) untouched for the same reason as before (already-applied changeset, checksum risk). Added new changeset **008-seed-default-brand.xml** (registered in db.changelog-master.xml), guarded by a precondition (skipped if a brand with code POKEMON already exists).
- Deliberately reused the exact placeholder UUID (11111111-1111-1111-1111-111111111111) that Satoshi@example.com's BRAND_ADMIN role_assignment in insert.sql already points at (that seed data's own comment flagged it as "replace with a real brand.brand_id once brands are seeded") - so this brand slots in as the real row behind that existing assignment with no other changes needed. Fields: rand_code='POKEMON', 
ame='Pokemon', license_status='ACTIVE', created_by_user_id = admin@example.com's user id.
- Verified via mvnw -q -o compile -DskipTests (clean) and a direct psql check against the live dev Postgres container (docker exec collectb psql ...) confirming changeset 007 had already auto-applied on a prior restart, but 008 (created after the app's last startup) is pending until the next restart - user chose to restart the IntelliJ-managed backend process themselves rather than have it restarted for them.
## 2026-10-03 20:45 (+03:00) - Standardized every insert.sql seed user on the same password "abc123"

- User asked for all users created by insert.sql to share the same password bc123. Previously admin@example.com and Satoshi@example.com each had a PASSWORD credential for Abc123 (capital A, set in changesets 005/006), and omri@example.com (the COLLECTOR seed user) had no PASSWORD credential at all - no way to log in as them.
- Left insert.sql/006 untouched (same already-applied-changeset/checksum reasoning as every other seed tweak this session). Added new changeset **009-reset-seed-user-passwords.xml**: an idempotent UPDATE rewriting admin/Satoshi's existing password_hash to the new value, plus an INSERT ... WHERE NOT EXISTS that only fires for Omri since he has no PASSWORD credential row yet.
- Generated the real argon2id hash for bc123 the same way as previous seed credentials: compiled a throwaway HashGen.java against collectb-identity's own classpath (mvnw dependency:build-classpath, plus commons-logging which that classpath build omitted) so it uses the exact same Argon2PasswordEncoder(16, 32, 2, 65536, 3) as PasswordEncoderConfig - byte-for-byte compatible with what the running app verifies against. Deleted the throwaway HashGen.java/.class/cp.txt afterward.
- Verified via mvnw -q -o compile -DskipTests (clean). Not yet applied to the live dev DB - requires a backend restart to pick up this new changeset (same as 007/008 from earlier in this session), which the user is handling themselves.

## 2026-10-03 21:00 (+03:00) - Consolidated Liquibase changelogs into a single clean "first run" seed (006-009 merged into 005/insert.sql)

- User said: since they're not in production yet, they can drop the dev DB and run Liquibase clean whenever needed - asked to remove every changelog that exists only as an incremental patch and isn't needed for a first run.
- Rewrote insert.sql (changeset 005) from scratch, merging in everything that changesets 006-009 had patched on top of it: all 3 seed users (admin/Satoshi/Omri) share one PASSWORD credential using the abc123 argon2id hash (previously only admin+Satoshi had Abc123, and Omri had none); the permission catalog uses the final COLLECTION:*/TEMPLATE:* keys (no BRAND_ prefix) with role_permission grants at the right granularity per role; a default Pokemon brand row is included, reusing the same placeholder brand_id that Satoshi's BRAND_ADMIN role_assignment already pointed at.
- While rewriting, found insert.sql had been externally edited and had two broken role_assignment rows that would silently match 0 users/roles: admin's assignment used email='admin@admin.com' (should be admin@example.com) and Omri's used email='omri@pokemon.com'/role_name='BRAND' (should be omri@example.com/role_name='COLLECTOR', matching the actual seeded role). Fixed both while consolidating.
- Deleted 006-seed-satoshi-password-credential.xml, 007-rename-brand-permissions.xml, 008-seed-default-brand.xml, 009-reset-seed-user-passwords.xml entirely, and trimmed db.changelog-master.xml down to just 001-005 (no more patch history).
- Verified against a brand-new Testcontainers DB: Liquibase applied all changesets cleanly from scratch (60 rows affected across the seed). Ran the full IT suite via -Dtest=CollectbApplicationTests,AuthControllerIT,PlatformUserAuthenticationFlowIT,Oauth2PkceAuthorizationCodeFlowIT,BrandControllerIT,AdminBrandControllerIT,BrandPortalControllerIT (mvn/mvnw test alone only runs CollectbApplicationTests by default - no Failsafe plugin or custom Surefire include pattern exists for *IT classes in this project, so IT suites always need an explicit -Dtest= list).
- First run surfaced 3 failures (401/BadCredentialsException logging in as admin@example.com) in BrandControllerIT and BrandPortalControllerIT - root cause was hardcoded literal "Abc123" (capital A) left over in those two test files' login calls, stale from before this session's password standardization to abc123. Fixed by updating those 3 call sites (2 in BrandPortalControllerIT, 1 in BrandControllerIT) to abc123; AuthControllerIT/Oauth2PkceAuthorizationCodeFlowIT/PlatformUserAuthenticationFlowIT only ever registered fresh users with Abc12345! so they were unaffected.
- Re-ran the same 7-class IT suite afterward: all 11 tests green (CollectbApplicationTests 1, AuthControllerIT 2, Oauth2PkceAuthorizationCodeFlowIT 1, PlatformUserAuthenticationFlowIT 1, BrandControllerIT 3, AdminBrandControllerIT 1, BrandPortalControllerIT 2). Final mvnw -q -o compile -DskipTests and ng build both clean.
- **Important for the user**: the live dev Postgres container still has the old changelog history recorded (006-009 as applied rows in databasechangelog) and insert.sql's content changed, so a plain app restart will now fail Liquibase's checksum validation on changeset 005. The dev DB needs to actually be dropped/recreated (not just have the app restarted) to pick up this consolidated seed - the user said they're prepared to do this themselves.

## 2026-10-03 21:05 (+03:00) - Moved role/permission/role_permission seeding into native Liquibase <insert> changes instead of raw SQL

- User asked for the insert into role, insert into permission, and insert into role_permission statements to be written as proper Liquibase XML changes rather than living in insert.sql.
- Split 005-seed-identity.xml's single sqlFile changeset into four changesets, each independently guarded by its own MARK_RAN precondition: **005-seed-roles** (8 <insert tableName="role"> elements, one per role, now using fixed literal role_id UUIDs instead of letting the table's gen_random_uuid() default pick one), **005-seed-permissions** (16 <insert tableName="permission"> elements with fixed literal permission_id UUIDs), **005-seed-role-permissions** (25 <insert tableName="role_permission"> elements wiring roles to permissions via those same literal UUIDs - no lookup subquery needed since both sides are now known literals), and the pre-existing **005-seed-identity-data** (unchanged sqlFile execution of the now-trimmed insert.sql) runs last.
- Removed the corresponding insert into role/permission/role_permission statements from insert.sql entirely (replaced with a short comment pointing at the new XML changesets); insert.sql now only seeds platform_user, identity_credential, brand, and role_assignment rows - the role_assignment inserts still look up role_id by role_name via a subquery (unaffected, since role rows exist by the time that changeset runs).
- Hit a **Liquibase checksum validation failure** on the first re-run: 005-seed-identity-data's content (and therefore its MD5 checksum) changed again by trimming insert.sql, but the dev Postgres container's databasechangelog table still had the checksum from the prior consolidation. Discovered in the process that these IT tests are **not actually using an ephemeral Testcontainers DB** - they connect straight to the local dev Postgres container via the plain spring.datasource.url in application.properties (no test-specific datasource/Testcontainers config exists in this project) - so every edit to an already-applied seed changeset requires actually dropping/recreating that same dev database before re-running tests, not just restarting the app.
- Dropped and recreated the collectdb database on the dev collectb container (terminated open backends, DROP DATABASE, CREATE DATABASE) to get a clean slate, then re-ran the same 7-class IT suite - all 11 tests green (CollectbApplicationTests, AuthControllerIT x2, Oauth2PkceAuthorizationCodeFlowIT, PlatformUserAuthenticationFlowIT, BrandControllerIT x3, AdminBrandControllerIT, BrandPortalControllerIT x2). Final mvnw -q -o compile -DskipTests and ng build both clean.
- **Correction to earlier session notes**: prior entries describing IT test verification as running "against a fresh Testcontainers DB" were inaccurate - there is no Testcontainers setup in this module; all IT tests share the one real dev Postgres instance the docker-compose/collectb container provides, which is why dropping/recreating the actual dev DB (as done here) is required whenever an already-applied changeset's content changes, not just for the user's own later local testing.

## 2026-10-30 - Upgraded backend baseline to Java 27 and Spring Boot 4.1.2
- Updated the root Maven parent from Spring Boot 4.1.1 to 4.1.2 and set the shared `java.version` to 27, so the complete reactor (Identity, Catalog, and Platform API) targets Java 27.
- Updated the Platform API's Spring Framework comment to refer to Boot 4.1.2.
- Confirmed Spring Boot 4.1.2's official system requirements list compatibility through Java 27; JDK 27 reached general availability on 2026-09-15.
- Correction (2026-10-30): JDK 27 is installed at `C:\Users\u721747\.jdks\openjdk-27.0.1.0.3`; the earlier probe only checked `C:\Program Files\Java` and missed this installation. The Maven wrapper defaults to JDK 21 because the current `JAVA_HOME`/`PATH` do not select the `.jdks` installation. The earlier Java-23 test attempt reached application startup but failed because PostgreSQL at `localhost:5432` was unavailable.

## 2026-10-30 - Isolated backend integration tests with PostgreSQL Testcontainers
- Added Spring Boot Testcontainers support and the Testcontainers PostgreSQL module to `collectb-platform-api` test dependencies.
- Added a shared Spring test configuration that provides a managed `postgres:16-alpine` container with `@ServiceConnection`; imported it into all six application-context/integration test classes. The container supplies PostgreSQL connection details to Spring, so tests no longer use the development database configured at `localhost:5432`; Liquibase creates the schema and seed data in the disposable test database.
- Initially verified with Rancher Desktop/Docker using `mvnw.cmd -Djava.version=21 -Dsurefire.failIfNoSpecifiedTests=false -Dtest=CollectbApplicationTests,AuthControllerIT,PlatformUserAuthenticationFlowIT,Oauth2PkceAuthorizationCodeFlowIT,BrandControllerIT,BrandPortalControllerIT test`: all 10 tests passed. Correction (2026-10-30): JDK 27 is installed; the override was used only because the Maven wrapper was running under JDK 21 by default. A Java 27 rerun is recorded below.
- Re-ran the same 10 tests with `JAVA_HOME=C:\Users\u721747\.jdks\openjdk-27.0.1.0.3` and that JDK's `bin` prepended to `PATH`, without overriding `java.version`: all 10 passed and Maven used JDK 27.

## 2026-10-31 - Reviewed design document for the next implementation step
- Re-read `C:\private\Colletb\Collectable Platform Design & Tech Stack.docx`, section 2.12. Its stated immediate next step is to validate the modular design through the high-level domain model, Platform API module boundaries/deployment split, and main sequence flows (create collection, mint collectible, assign, verify ownership, transfer ownership) before investing further in schemas, API contracts, smart contracts, or infrastructure automation.
- Recommendation: complete and reconcile those design artifacts with the current codebase, then turn the MVP scope into a prioritized backlog. Collection/template implementation remains a near-term product slice, but should follow that design validation rather than be treated as the immediate next step. Keep marketplace, auctions, complex trading, AI recommendations, multi-chain support, and advanced fraud detection deferred until core ADC issuance, custody, ownership, verification, and registry flows are proven.
- Created `docs/design/mvp-architecture-validation.md` as a working design artifact: it records the conceptual domain model, intended bounded-context ownership and deployment shape, current module/code gaps, and Mermaid sequences for collection creation, ADC issuance/custodial assignment/blockchain proof, verification, and transfer. It also lists unresolved policy decisions to settle before database/API implementation. These flows are proposals aligned to the DOCX, not claims that the functionality exists.
- User selected splitting Brand from Catalog now. Added the `collectb-brand` Maven module and moved Brand entities, service, repository, web API, DTOs, and license status into the `com.example.collectb.brand` package. Updated the root reactor/dependency management and Platform API dependencies; the existing Catalog module now represents the separate, not-yet-implemented collection/template context. Updated Platform API composition controllers and brand-scope authorization documentation to use the new module. The shared Liquibase brand/catalog schema is unchanged.
- Updated the architecture validation artifact and POM descriptions to reflect the implemented module boundary. Moved `BrandControllerIT` into the Brand test package; no API routes or behavior were intentionally changed.
- Verified the complete targeted Platform API suite after the split: 10 tests across application startup, identity/authentication, PKCE, brand API, and brand portal passed with no failures or errors under Java 27.
- Added a prioritized MVP implementation backlog to the architecture artifact. It puts decision closure first, then Catalog, Collector, ADC/Ownership, custody, blockchain proof, verification, and minimum audit/history/notification; it keeps marketplace and other deferred capabilities out of scope. The next code slice is Catalog, with issuance gated on both a published template and Collector eligibility.

## 2026-10-31 - Implemented Catalog collection and template workflows
- Implemented the Catalog vertical slice in the separate `collectb-catalog` module: Brand-scoped collection, collectible-template, and media-reference persistence/services and nested Platform API endpoints. Added lifecycle operations for draft editing, review submission/withdrawal, independent approval or change requests, publication, retirement, and template cloning, with permission and Brand-scope enforcement.
- Added publication guards: review requires an eligible review state and a reviewer distinct from the creator/last editor; a collection cannot publish until at least one of its templates is published. Approval, publication, and retirement enforce recent step-up authentication (`mfa` or `mfa_pwd`).
- Extended Liquibase with the Catalog workflow fields, constraints, permissions, and grants without rewriting previously applied migrations. Added a Platform API adapter for Catalog's Brand policy port so mutations require an active Brand license.
- Added the Brand Portal Catalog screen and typed API models for collection/template management, lifecycle actions, traits, and registering media references.
- Added `CatalogWorkflowIT` coverage for the editor-created collection/template/media path, editor submission, rejection of ordinary-password review, successful reviewer/template/collection publication with an MFA-strength token, the published-template prerequisite, and cross-Brand access denial.
- Media registration references existing HTTPS/S3 objects and validates their checksum metadata; it is not an upload workflow, and S3/CloudFront upload integration is still absent. Login currently issues password-strength tokens only, so actual MFA step-up is also not yet available to portal users.
- Verified with Java 27 Maven tests for `CollectbApplicationTests`, authentication, PKCE, Brand, Brand Portal, and Catalog workflows: 12 tests passed with no failures or errors. `npm run build` also completed successfully in `collectb-admin-portal`.

## 2026-11-01 - Fixed Brand Admin user details and scoped role controls
- Debugger evidence showed a Brand Admin caller reaching `UsersController.getUserDetail` without `PLATFORM_IDENTITY:MANAGE`. The Users list supported Brand Admins but the detail reads and unconditional global role-catalog request were platform-admin-only.
- Added a shared visibility policy to Identity's user-summary, role-assignment, and effective-permission reads. Self-view and platform identity administrators retain full detail; Brand Admins can view users assigned to their managed Brands, with assignments and derived permissions limited to those Brands. Unrelated-user requests remain forbidden. Managed-Brand resolution reuses the existing database-backed active Brand Admin assignments.
- Updated the Users dialog to request the global role catalog only with `PLATFORM_IDENTITY:MANAGE`; Brand Admins select a managed Brand and fetch its assignable roles. Brand grants/revocations use the existing scoped endpoints rather than broadening global role-management permissions. Identity editing remains restricted, self-revocation controls remain hidden, and unrelated-scope revoke controls are hidden.
- Cleared stale detail content on opening the dialog and made detail-fetch and role-picker errors visible rather than leaving a blank picker or endless loading message. Updated the architecture artifact and directly related API documentation.
- Verified the Satoshi self-view regression, managed-Brand filtering, self/platform full visibility, unrelated-user denial, scoped role choices, and denial of Brand Admin global role grants using the three passing `BrandPortalControllerIT` tests under Java 27 with disposable PostgreSQL. Five Users frontend tests passed, and the Angular production build succeeded.

## 2026-11-01 - Removed duplicate users from the Users list
- Changed the Brand Admin Users listing from one row per role assignment to one row per user ID, reusing the existing platform-admin role summary format. Multiple visible roles/Brands are summarized together, and the assignment date is the latest visible grant. Existing managed-Brand filtering and stale-Brand handling are preserved.
- Updated the grid to show a Roles summary instead of a single Brand/role row. Removed the ambiguous inline revoke column; per-assignment revocation remains available in Details with existing scope and self-view restrictions.
- Extended the backend regression to check one row for multiple roles in one Brand, one row across multiple managed Brands, and no leakage of unmanaged roles; platform-admin results remain unique too. Three targeted backend tests and five frontend tests passed, and the Angular production build succeeded.

## 2026-11-01 - Grouped Users with access on both Brand detail screens
- The earlier deduplication applied to the main Users tab only; Brand detail's separate Users with access grid still displayed one row per assignment. Added shared user-ID grouping to both Brand Portal and Platform Admin Brand detail screens.
- Each user now appears once with a combined Roles summary and latest assignment date. A shared action renderer exposes explicitly labeled per-role revoke buttons, preserving individual assignment IDs and existing scoped endpoints rather than arbitrarily revoking one role or all access. Action cells wrap with automatic height for multiple roles.
- Kept assignment-shaped backend APIs unchanged. Two grouping tests passed and the Angular production build succeeded.

## 2026-11-01 - Enabled temporary development Catalog MFA bypass
- User requested approval without MFA for now, with a visible reminder that MFA is mandatory for Production. Added `collectb.catalog.allow-development-mfa-bypass` in the `development` profile; the local default profile is now development. The bypass applies consistently to Catalog review, publishing, and retirement without weakening role permissions, Brand scope, lifecycle, or independent-review checks.
- Exposed the effective `catalogMfaRequired` flag through `/api/v1/me`, allowing the Catalog screen to enable privileged actions under the development policy and display a persistent warning that MFA is mandatory for Production. Authentication strength is not fabricated or changed.
- MFA remains enforced outside development. A bypass configured outside development or alongside `prod`/`production` rejects startup. Production must explicitly select its production profile, such as `SPRING_PROFILES_ACTIVE=production`; strict local behavior can be restored by setting the bypass property to false.
- Verified strict and development Catalog integration paths (including password-token approval in development and rejection under strict enforcement), cross-Brand restrictions, and production-profile rejection tests. Targeted backend tests passed; all eight existing portal tests and the Angular production build passed. Real MFA integration remains pending.

## 2026-11-01 - Highlighted required template fields after submission
- Wired the Catalog template form to Angular form validation. After Create template/Save changes/Create clone is submitted, invalid required inputs have red borders and inline field messages; whitespace-only required text is rejected, and missing/nonpositive edition size is marked invalid. Invalid forms do not issue an API request.
- Added accessible invalid-state attributes and reset validation when starting, editing, cloning, cancelling, switching collections, or successfully saving. Corrected inputs stop showing errors as they become valid; optional template fields remain optional.
- Verified the production build and a rendered form regression covering submission highlighting, no API request for invalid input, whitespace-only values, corrected fields, and validation reset.

## 2026-11-01 - Added project-specific Security and Architect agents
- Created `.github/agents/security.agent.md` and `.github/agents/architect.agent.md` using GitHub Copilot custom-agent frontmatter and read/search tool restrictions. Neither agent can edit files, execute commands, or spawn other agents; model selection inherits the environment default.
- Security focuses on authentication, Brand-scoped authorization, role management, Catalog approval/MFA exceptions, and future issuance/pack/ownership integrity. It reports evidence-backed severity/confidence findings and remediation without modifying code.
- Architect focuses on design alignment, module ownership, contracts, lifecycle protocols, idempotency/concurrency, custody/blockchain consistency, and acceptance criteria. Both use the repository architecture reference, disclose unavailable DOCX access, distinguish proposals from implemented behavior, and hand documentation updates back to the coordinating agent.

## 2026-11-01 - Clarified collectible-pack planning status
- Checked the design DOCX and current architecture backlog for packs. The DOCX mentions Collector Portal pack-opening/reveal experiences and animation tooling, but does not define pack composition, allocation, ownership, or opening rules. The current backlog does not contain an explicit pack implementation slice.
- Proposed a future pack slice: Catalog-owned pack definitions and composition, owned sealed-pack instances and atomic/idempotent opening, edition-safe allocation and collectible issuance, then Collector Portal reveal UX. These are recommendations, not implemented or approved requirements. Fixed versus randomized contents and whether unopened packs are transferable remain decisions to settle; reliable issuance and Collector eligibility are prerequisites.
## 2026-11-21 - Migrated project setup to Claude Code
- Added `CLAUDE.md` with module ownership, build/test commands (including the required `-Dtest` pattern for `*IT` classes and the JDK 27 / Docker prerequisites), architectural invariants, conventions, and the plan → implement → test → review → log workflow.
- Converted the design DOCX to `docs/design/platform-design-and-tech-stack.md` (text and tables, no images) so agents can search it; the DOCX remains the original.
- Ported the Copilot `architect` and `security` agents to Claude Code subagents under `.claude/agents/`, pointing them at the markdown design doc; added a `test-runner` subagent that runs Maven/Testcontainers and portal suites and returns only a pass/fail summary. The `.github/agents/` originals are kept unchanged.

## 2026-11-24 - Collector module (P2): profile reads and eligibility port
- Added `collectb-collector` (entity, enums, service, `CollectorEligibilityPolicy` port with sealed result `Eligible`/`Ineligible(reason)`/`NotFound`), `GET /api/v1/collectors/me` and `GET /api/v1/admin/collectors/{id}`. Eligible = account ACTIVE and eligibility ELIGIBLE; KYC/onboarding do not gate. Registration now creates the profile in the same transaction through `CollectorRegistrationPort` (identity) with `CollectorRegistrationAdapter` in platform-api.
- Schema (pre-release, no deployed data, so consolidated into the original changelogs instead of new migrations): CHECK constraints matching the Java enums added to `003-collector.xml`; new `COLLECTOR_PROFILE:READ_ANY` permission and its PLATFORM_ADMIN grant added to `005-seed-identity.xml`; the seeded dev collector (Omri) gets a profile row in `insert.sql`. No backfill changeset is needed because nothing predates the module. Decisions: separate admin permission, enums + CHECKs. Local databases must be recreated (`docker compose down -v`) because applied changesets were edited.
- Reviews: code-reviewer fixes applied (unauthenticated-assertion tolerance, extra tests). Security review found nothing exploitable; open notes: collector status is not synced with Identity, `CollectorActor` returns 500 on a malformed claim (same as `CatalogActor`).
- Verified: full backend suite `-Dtest=*IT,*Test,*Tests` = 37 tests, 0 failures (19 in `CollectorIT`, plus `CollectorRegistrationRollbackIT`). No portal changes.

## 2026-11-24 - Pre-release schema rule: edit changesets in place
- Decision: until the platform goes public there is no deployed data, so changelogs are edited in place and consolidated instead of adding migration/backfill changesets. Recorded in `CLAUDE.md` (Liquibase invariant), the `sdlc` skill and the `code-reviewer` agent so it does not need to be repeated.
- Applied to the Collector slice: removed changesets 007-009 and folded their content into `003-collector.xml`, `005-seed-identity.xml` and `insert.sql`; recreated the local database (`docker compose down -v`). Verified: full backend suite 37 tests, 0 failures, and a smoke test of `/collectors/me` for the seeded collector on the fresh database.

## 2026-11-24 - Dev seed data reference
- Added `docs/dev-seed-data.md` listing the seeded platform users (admin, Satoshi, Omri), their development-only password, roles/scopes, the Pokemon brand, local endpoints and the reset command, as the single convenient reference. Updated the CLAUDE.md credentials convention to point to it (previously it forbade copying credentials into docs).

## 2026-11-24 - Add role from the Roles screen
- New `POST /api/v1/roles` (`RolePermissionAdminService.createRole`, PLATFORM_IDENTITY:MANAGE only): name and type must be upper-case identifiers, duplicate names are rejected, new roles start with no permissions (map them on the Role permissions screen).
- Roles screen shows an "Add role" dialog (name, type/scope, description, privileged) to platform admins only.
- Verified with new `RoleCatalogIT` (4 tests: create, duplicate, invalid input, brand admin and collector get 403), portal `npm run build` and `ng test` (9 passing).

## 2026-11-24 - Reorganized design doc and validation-doc gap fill
- Added `docs/design/platform-design-and-tech-stack-reorganized.md`: the design `.docx` regrouped into 8 parts (vision/scope, domain, services, flows, identity, tech stack, continuity, delivery) plus appendices. The `.docx` and the older `platform-design-and-tech-stack.md` conversion are unchanged. The earlier conversion had dropped every nested table (all field-level domain tables, on/off-chain split, supporting objects, cardinalities) and the History/Timeline Service row; they were re-extracted directly from the `.docx` XML and restored. Appendix C lists 12 inconsistencies in the source (e.g. ADC state names, Java 21 vs 27, Kafka vs outbox, example issuing from an APPROVED template) for a decision rather than silently fixing them.
- Compared against `mvp-architecture-validation.md` and added what it lacked: brand onboarding/application workflow, blockchain anchoring and passport version model with the source's recommended defaults, lifecycle state reference with conflicts, timeline visibility scopes, authorization requirements (step-up, separation-of-duties roles, missing issuer role), platform continuity requirements, and a tech-stack alignment table. New decisions 9-13, proposed backlog item P8, and an extra implementation-gaps bullet.
- Verified by checking that every paragraph/cell of the `.docx` text appears in the new file (only headings, intentionally rewritten stack prose, and removed conversational lines differ). No code or tests touched.

## 2026-11-24 - Word edition of the reorganized design
- Generated `Collectable Platform Design & Tech Stack (reorganized).docx` from `docs/design/platform-design-and-tech-stack-reorganized.md` (cover page, table of contents field, numbered headings, styled tables, header/footer page numbers). The original `.docx` was left untouched; the generator lives only in the session scratchpad, so regenerate from the markdown if the content changes.
- Verified structurally only (valid zip/XML, 51 tables, text present); not rendered visually because LibreOffice/pandoc are not installed. Word will offer to update the table of contents on first open.

## 2026-11-24 - Validation doc second pass
- Restructured `docs/design/mvp-architecture-validation.md`: how-to-read note and contents, domain terminology table, ER diagram extended with the source's supporting objects (brand application, registry checkpoint, blockchain event, vault item) and the 1:1 registry cardinality, richer ownership-table rows (custody self-custody path, notification channels, audit/history views, marketplace never the ownership authority).
- Added issuance reliability/security requirements from the source flow, extra tech-alignment rows (token claims, design system, real-time, deployment), an MVP-capability traceability table, and moved the Users/Roles screen behavior notes to an "Implemented behavior notes" section. Fixed a stale line that still called P2 the next slice (P2 is done; P3 is next).
- Docs only; no code or tests touched.

## 2026-11-24 - Kanban task breakdown
- Added `docs/backlog/kanban-tasks.{md,csv,json}`: 86 small tasks (S/M/L) derived from the validation-doc backlog P0-P8 and implementation gaps, grouped in 12 epics, each with dependencies, blocking decisions, acceptance criteria and hints, plus a definition of done and a pickup prompt for Claude.
- 12 `decision` cards (D-01..D-12) capture the open product decisions so they are asked, not assumed; 9 tasks start Ready, 65 Blocked on dependencies/decisions.
- Verified that all dependency ids exist and the graph has no cycles (generator script validates this); no code touched.

## 2026-11-30 - Reorganized design becomes the main design
- Renamed `docs/design/platform-design-and-tech-stack-reorganized.md` to `platform-design-and-tech-stack.md` and the previous flat conversion to `platform-design-and-tech-stack-old.md` (marked superseded); likewise the Word files: the reorganized `.docx` now carries the original name and the original is `Collectable Platform Design & Tech Stack (old).docx`.
- Updated references in `CLAUDE.md`, the validation doc header and links, the architect and security agent notes (the security note now points to section 5 instead of old 2.2.x numbers), and the design doc's banner. Earlier `description.md` entries keep the old names as history.
- Verified no remaining links to the `-reorganized` filename outside the log; docs only, nothing committed.
- Regenerated the main `.docx` from the renamed markdown so its cover and banner no longer say 'reorganized' or 'original unchanged'.

## 2026-11-30 - Landing-page recommendation recorded on D-08 and D-12
- Recorded the recommendation on kanban cards D-08 (Brand Application in MVP) and D-12 (first collector surface): one shared login, separate collector and brand entry points, brand path as an application funnel, role-based routing after login. Regenerated `docs/backlog/kanban-tasks.{md,csv,json}`; still 86 tasks, graph valid. Recommendation only; both decisions remain open for the user.

## 2026-11-30 - Taskbridge kanban connected and backlog imported
- Added the `taskbridge` MCP server (local scope, not committed, since the URL carries the agent id) and the `.claude/skills/kanban` skill (list, pick ready task, claim, report; ticket text treated as data).
- Imported all 86 tasks from `docs/backlog/kanban-tasks.json` into the Taskbridge project "Collectb": dependencies (including decision links) as `depends_on`, priority P0 urgent / P1-P2 high / P3-P5 medium / P6-P7 low, tags epic/type/size/prio, `exec_order` topological, acceptance criteria as structured fields; 9 Ready tasks in `todo`, the rest in `backlog`.
- Verified via `tasks_get` (dependencies stored, `is_ready` correct) and per-task update results. All tasks landed in sprint 1 (server default), not only the Ready ones.

## 2026-11-30 - Implementation options added to decision tasks D-01..D-12
- Appended an "Implementation options" section to each of the 12 decision cards on the Taskbridge board: 4 options each with technologies/third parties, pros/cons and a recommendation. Original descriptions and acceptance criteria are unchanged; no status moves. Vendor and library details come from general knowledge and are flagged on each card as "verify before selecting".
- Recommendations only; every decision remains open for the user.

## 2026-12-01 - CAT-01 template lifecycle rejection ITs
- Added `CatalogTemplateLifecycleRejectionIT` (collectb-platform-api, test-only, no production change): 8 tests proving illegal template transitions return 409 and leave the template unchanged (review before submit, publish before approve, edit/delete/resubmit of APPROVED and PUBLISHED, withdraw outside READY_FOR_REVIEW, retire of non-published, double submit/approve, publish after retire), and that the creator or last editor cannot approve their own template (403), each with an independent-reviewer control. Runs with `collectb.catalog.allow-development-mfa-bypass=false`.
- Verified: new class 8/8, full backend suite 48/48 before the final test additions, class re-run 8/8 after them. code-reviewer: no blocking findings, gaps fixed (last-editor control, reviewer fields null on rejected calls, extra transitions). security: no vulnerabilities.
- Known limits / follow-ups: the test hand-builds an MFA-strength JWT, so it shows step-up is accepted, not that a password-only token is refused (CAT-03). Untested: cross-brand review, BRAND_EDITOR attempting review/publish/retire, suspended-brand publish, whether the author may publish/retire their own template (design question). The seed admin login is hardcoded in the test like in 5 other ITs, which CLAUDE.md says to avoid.

## 2026-12-01 - CAT-02 collection lifecycle rejection ITs
- Added `CatalogCollectionLifecycleRejectionIT` (test-only, no production change), 11 tests: illegal collection transitions return 409 and leave the collection unchanged (review before submit, publish before approve, publish without a published template, edit after DRAFT, delete when submitted/approved/holding templates, withdraw outside review, retire of non-published); creator/last editor self-review returns 403 with independent-admin controls; delete is 403 for BRAND_EDITOR and allowed for BRAND_ADMIN (seed grants COLLECTION:DELETE to BRAND_ADMIN only).
- Cross-brand: another brand's collection returns 403 on every read/write/review/publish/retire call under its own URL, 404 under the caller's brand URL, with no name or id leaked in any response or list; brand B's collection verified unchanged.
- Verified: class 11/11, full backend suite 62/62. code-reviewer and security subagents not run for this task. Follow-ups: whether a template may be created in an APPROVED collection, REQUEST_CHANGES path.

## 2026-12-01 - CAT-03 MFA enforcement ITs
- Added `CatalogMfaEnforcementIT` (test-only, no production change), 2 tests with `allow-development-mfa-bypass=false`: collection and template approve/publish/retire each return 403 for a password-only login token, a JWT with `auth_strength=pwd` and a JWT without the claim, state unchanged, then succeed with an identical MFA token (so MFA is the only variable). This closes the gap noted in CAT-01 (synthetic MFA tokens only proved acceptance).
- Startup guard: `CatalogStepUpAuthorizationService` in a Spring context fails with the bypass enabled under no profile, prod, production, development+prod and development+production; starts under development only; MFA stays required in production when the bypass is off. Uses an ApplicationContextRunner with the real bean, not the full app.
- Verified: both classes pass, full backend suite 62/62. code-reviewer and security subagents not run for this task.

## 2026-12-02 - CAT-04 media storage port with local dev adapter
- Added `MediaStoragePort` (store/stat/exists/checksum/readUri) with `StoredObject`, three exceptions and `MediaObjectKeys` in `collectb-catalog`, and `LocalFileSystemMediaStorageAdapter` in `collectb-platform-api`. Keys are always `brands/{brandId}/media/{uuid}/{name}` (ASCII names, no Windows reserved names or trailing dot) and every method rejects another brand's key. `MediaAssetService.register`, the controller and Liquibase are unchanged; nothing calls the port yet (CAT-05 wires it in).
- The dev adapter exists only with `collectb.media.storage.type=local` (set only in `application-development.properties`) and refuses to start unless the `development` profile is active or if `prod`/`production` is. It checks paths and symlinks against the storage root before creating directories, enforces the size limit while streaming, rejects empty uploads, and returns opaque `local:/` URIs instead of server paths. Decision: 50 MB default is the constant `MediaStoragePort.DEFAULT_MAX_UPLOAD_BYTES`, not a property.
- Verified: new unit tests 17 pass, 1 skipped (symlink-escape test cannot create symlinks on this Windows machine; runs on Linux CI). The full backend suite (including `CatalogWorkflowIT` as the registration-unchanged regression) was NOT run because Docker was unavailable. code-reviewer and security subagents found no blockers; their fixes were applied.
- Follow-ups: CAT-05 must reject `file:`/`local:` URIs, never return `storageUri` or exception causes in API responses, and map `MediaObjectNotFoundException` to 404 (it would be 500 today); CAT-07 must enforce the upload size plus a multipart limit; the S3 adapter (CAT-06) must reuse `MediaObjectKeys`.

## 2026-12-02 - CAT-05 verify media existence and checksum on registration
- `MediaAssetService.register` now registers only objects that exist in platform media storage and whose content matches the supplied SHA-256 or SHA-512 checksum (algorithm chosen by digest length). `MediaStoragePort` gained `resolveKey(brandId, uri)` and `checksum(brandId, key, algorithm)`; new `MediaChecksumAlgorithm` and `MediaStorageNotConfiguredException`. Decisions (user): external https/s3 references are rejected ("upload the file first"), registration fails closed with 503 when no adapter is configured, both checksum algorithms are verified.
- Also: the stored `storageUri` is the adapter's canonical URI (so alternate spellings cannot create duplicate registrations), a declared `fileSizeBytes` must match the stored size, a vanished object is a 400, `register` is no longer `@Transactional` (hashing must not hold a DB connection; the save is atomic and the unique constraint covers races), `CatalogController` maps storage failures to a generic 503 and logs the cause, and the portal media form copy no longer promises external URLs.
- Verified: full backend suite 92 run, 0 failures, 1 skipped (symlink test, Windows privilege); portal `npm run build` and `npx ng test --watch=false` pass. code-reviewer and security reviews: no blockers or medium findings; fixes applied. New tests: `MediaAssetRegistrationIT` (9), `MediaAssetRegistrationWithoutStorageIT` (1), adapter tests for SHA-512 and `resolveKey`.
- Follow-ups: the portal cannot register media until the upload UI (CAT-07) and a production adapter (CAT-06) exist; the S3 adapter must keep object keys immutable (verification and save are not atomic) and return a canonical URI from `readUri`; contentType is still client-supplied; hashing is unthrottled but bounded by the 50 MB upload limit.


## 2026-12-02 - CAT-06 S3 + CloudFront media storage adapter and upload tickets
- Added `S3MediaStorageAdapter` (AWS SDK v2, BOM 2.59.15, URL-connection HTTP client) behind `MediaStoragePort`, selected by `collectb.media.storage.type=s3`. Objects are written once (`If-None-Match: *`), SHA-256 is read from S3's verified full-object checksum (otherwise streamed; SHA-512 always streamed), `resolveKey` accepts only `s3://<bucket>/<prefix><key>` and `https://<cloudfront-domain>/<key>`, and the stored URI is the canonical `s3://` form. Credentials come only from the AWS default provider chain; there is no credentials property.
- New `POST /api/v1/brands/{brandId}/media-assets/upload-url` (same brand-scoped `MEDIA_ASSET:UPLOAD` as registration) returns a presigned PUT ticket with signed length, content type and SHA-256; allowed types exclude SVG; dev adapter answers 501, no adapter 503. `MediaStorageSelectionGuard` fails startup for unknown types and, under prod/production, unless `type=s3` (plus CloudFront domain required; endpoint-override development-only). Registration additionally rejects objects larger than the storage limit, a declared contentType that differs from the stored object's, and maps a concurrent duplicate to 400; object UUID segments must be lower-case.
- Verified: full backend suite 116 run, 0 failures, 1 skipped (symlink, Windows). New: `S3MediaStorageAdapterTest` (14, incl. a real offline presigner signed-headers check), `S3MediaStorageConfigurationTest` (5), `MediaUploadUrlIT` (3). code-reviewer and security reviews: no blockers; findings fixed except those below.
- Follow-ups: not exercised against real S3/MinIO (add an opt-in IT: correct PUT, wrong body, second PUT 412, expiry); `cdnUri` is still client-supplied (derive it server-side from the adapter); contentType check only applies where the adapter reports a type (S3); register hashing is unthrottled (bounded by upload limit); no rate limit or audit log for ticket issuance; orphaned uploads need a bucket lifecycle rule.

## 2026-12-02 - CAT-07 Portal media upload UI
- The catalog page now has an "Upload artwork/media" form: pick a file, it is validated client-side (allowed types without SVG, 50 MB, file-name rules mirroring the backend), SHA-256 is computed in the browser, an upload ticket is requested from `POST .../media-assets/upload-url`, the file is PUT straight to storage with the ticket's required headers (PrimeNG progress bar), and then registered so the platform verifies it. The manual storage-URI form stays as an "advanced" section (the only path on the development local adapter, which answers 501 for tickets).
- The auth interceptor only attaches the bearer token to `/api/` URLs, so the absolute presigned URL never receives it; a test asserts the PUT carries no Authorization header. New: `core/media-upload.ts` (validation, hashing, error messages), API methods `createMediaUpload`/`uploadToStorage`, models for the ticket.
- Verified: `npx ng test --watch=false` 19 passed (media-upload spec, upload flow happy path, storage 403, ticket refusal, invalid file) and `npm run build` succeeds. Not verified in a browser against real S3 (needs bucket CORS for the portal origin: allow PUT and the signed headers).

## 2026-12-02 - S3 adapter integration test against a real S3-compatible server
- Added `S3MediaStorageLocalStackIT` (Testcontainers `GenericContainer`, `localstack/localstack:3.8`, signature validation on): builds the client through the production `S3MediaStorageConfiguration` (endpoint override, default credential chain via system properties) and does real HTTP PUTs with the ticket's exact headers. Covers: correct upload accepted and verifiable (stat, SHA-256, streamed SHA-512, `resolveKey`), wrong body refused (4xx, no object), second PUT to the same key refused (409/412, original intact), expired ticket refused, wrong length refused, server-side `store` and missing-object handling.
- Decision: MinIO was the first choice but `minio/minio` is no longer pullable from Docker Hub (and quay requires auth), so LocalStack is used; no new Maven dependency (the JUnit Testcontainers extension is not on the classpath, so the container is started and stopped by hand). Needs Docker and a one-time image pull.
- Verified: 6 tests, 0 failures. Caveat: LocalStack is not AWS, so conditional-write and checksum behaviour on real S3 is still only assumed; the portal-to-bucket CORS setup is also untested.

## 2026-12-02 - MinIO in docker-compose for trying portal uploads
- `docker-compose.yml` gained an optional `minio` service (`bitnamilegacy/minio:2025.5.24-debian-12-r5`, API :9000, no web console, bucket `collectb-dev-media` created on start, dev-only root credentials in the compose file) so the portal upload flow can be tried locally with `COLLECTB_MEDIA_STORAGE_TYPE=s3` and `..._S3_ENDPOINT_OVERRIDE=http://localhost:9000` (the exact variables are in the compose comment). Docker Hub no longer serves `minio/minio` (quay needs auth), so this is Bitnami's frozen legacy build: local use only, no security updates.
- `S3MediaStorageLocalStackIT` can target a running server (`-Dcollectb.it.s3.endpoint/access-key/secret-key`); otherwise it starts LocalStack.
- Verified: the same 6 tests pass against LocalStack and against this MinIO (presigned PUT with signed checksum/length/`If-None-Match`, wrong body/length refused, second PUT refused, expired ticket refused). Portal-in-browser against MinIO not exercised by me.

## 2026-12-02 - Second seeded brand admin and review buttons hidden for own content
- Seed: added `reviewer@example.com` ("Brand Reviewer", `BRAND_USER`, `BRAND_ADMIN` on the Pokemon brand, same dev password) to `insert.sql`, edited in place per the pre-release rule; `docs/dev-seed-data.md` and the 005 comment updated. Reason: the creator or last editor cannot review their own catalog content (`requireIndependentReviewer`), and the only seeded brand admin (Satoshi) could therefore never approve what Satoshi created. There is no separate reviewer role; only `BRAND_ADMIN` holds `*:APPROVE`. Existing local databases must be recreated to get the user.
- Portal: the Approve and Request changes buttons for collections and templates are no longer shown to the creator or last editor; a note explains that someone else must review. The API rule is unchanged and still authoritative.
- Verified: portal `npx ng test --watch=false` 27 passed and `npm run build` ok; backend ITs touching the seed (RoleCatalogIT, CollectorIT, BrandPortalControllerIT incl. a new reviewer sign-in test, AuthControllerIT, PlatformUserAuthenticationFlowIT, CatalogWorkflowIT) pass.

## 2026-12-03 - Development seed data can no longer run in production
- The `005-seed-identity-data` changeset (`insert.sql`: seed users with the published dev password, Pokemon brand, role assignments) now has Liquibase context `dev-seed`. `application.properties` sets `spring.liquibase.contexts=baseline` (Liquibase runs every changeset when no contexts are set, so this must stay set) and only `application-development.properties` adds `dev-seed`. Roles, permissions and grants stay context-free reference data so production still gets them.
- New `DevSeedDataGuard` (a `BeanFactoryPostProcessor`, so it fails before Liquibase runs) refuses to start `prod`/`production` when `dev-seed` is active or `spring.liquibase.contexts` is blank. Tests: `DevSeedDataGuardTest` (4) and `SeedDataContextIT` (real Postgres: with only `baseline` there are roles/permissions but zero users, credentials, role assignments and brands).
- Consequence/follow-up: production now starts with no users, so a first-admin bootstrap (e.g. one-time setup via environment/secret, not a seeded password) is needed before a real deployment. `spring.profiles.default=development` still applies when no profile is set, so production must set `SPRING_PROFILES_ACTIVE=prod` explicitly. `docs/dev-seed-data.md` and the CLAUDE.md seed line updated.

## 2026-12-03 - Sample published collection and template for the Pokemon brand (dev seed)
- New dev-only changeset `007-seed-catalog-demo` (context `dev-seed`, `catalog-demo.sql`): artwork row, `CELEBRATIONS-25` collection and `CHARIZARD-004` template, both `PUBLISHED`, authored by Satoshi and approved by the second brand admin (independent review holds). Fixed ids; the artwork `storage_uri` is `s3://collectb-dev-media/...` (the compose MinIO bucket). Published rather than draft so it is immediately usable as issuable catalog content; delete/clone/edit flows can be tried on content the tester creates.
- Liquibase cannot upload files, so `DevSeedMediaUploader` (development profile + `type=s3`) puts the bundled `dev-seed/cel25c-004.png` (user-supplied card image, 608186 bytes) at the key the row points to using `If-None-Match: *`; it is idempotent and failures are only logged. The image is packaged in the jar (~600 KB) even though it is only used in development.
- Verified: `DevSeedCatalogIT` (rows, authored/reviewed by different users, checksum and size equal the bundled image, valid brand key), `DevSeedMediaUploaderTest` (3), `SeedDataContextIT` extended (baseline context has no collection/template/media), and a real start against the existing local DB + MinIO: rows inserted and the 594 KiB object uploaded.

## 2026-12-03 - scripts/dev.ps1 to run the local stack
- Added `scripts/dev.ps1` (`start|stop|status`, `-Storage minio|local`, `-NoBrowser`, `-Rebuild`, `-WithContainers`): starts the compose services, installs the modules once, starts the API with JDK 27 (found via JAVA_HOME or ~/.jdks) and the MinIO env (credentials read from the running container, not stored), retries once after the known JDK 27 JVM crash, starts the portal, waits for both ports. A script rather than a Claude skill so it works for the user and for Claude; one pointer line in CLAUDE.md.
- Verified: status, start with the API already running, stop, and a cold start (API up with the seed image, portal answering 200). Fixed along the way: docker's stderr progress is fatal under `$ErrorActionPreference='Stop'` in PowerShell 5.1, and `cmd /c` needs an explicit quoted `mvnw.cmd` path.

## 2026-12-03 - Minor dependency updates (portal + BouncyCastle + AWS SDK)
- Portal: Angular 22.1.7 -> 22.3.2 (CLI/build 22.3.0), PrimeNG 22.1.6, @primeuix/themes 3.1.1, primeicons 8.1.0, AG Grid 36.3.0, tslib 2.9.1, prettier 3.10.2, vitest 4.1.12. The lockfile was regenerated because Angular's exact-version peer pins block an incremental upgrade (large lockfile diff, no other package.json changes). Deliberately skipped majors: TypeScript 7, Vitest 5, jsdom 31.
- Backend: BouncyCastle 1.84 -> 1.87 (Argon2), AWS SDK 2.59.15 -> 2.59.16.
- Verified: portal 27 tests + production build; full backend suite 134 run, 0 failures, 1 skipped (one run hit the known JDK 27 JVM crash and passed on retry).

## 2026-12-03 - Spring Boot 4.1.2 -> 4.2.0
- Parent bumped to 4.2.0 (Spring Framework 7.1.0). No source, config or test changes were needed.
- Verified: full backend suite 134 run, 0 failures, 1 skipped (includes the OAuth2 PKCE flow, Liquibase, Testcontainers and S3 ITs); the API starts cleanly on the development profile against local Postgres + MinIO and serves OIDC discovery. Not browser-tested through the portal login.

## 2026-12-03 - CAT-10 catalog page reorganized (tabs, grids, dialogs, media library)
- Backend: `GET /api/v1/brands/{brandId}/media-assets/{id}/content-url` (new `MediaStoragePort.createDownload`, S3 presigned GET or CloudFront URL, `MediaAssetService.contentUrl` with the same brand-scoped `MEDIA_ASSET:READ` as the list; 404 other brand, 501 dev adapter). Tests: `MediaContentUrlIT` (3), `S3MediaStorageAdapterTest` (+3), a LocalStack presigned-GET check; verified live against MinIO (image fetched, 404/401 cases).
- Portal: the one-page catalog became tabs (Collections & templates | Media | Review queue for approvers). AG Grid tables with search + status filter, one primary action per row plus an overflow menu (rules in `catalog-actions.ts`, same permission/state/MFA/independent-reviewer gating as before), dialogs for collection/template/review/upload, PrimeNG confirm dialog instead of `window.confirm`, per-item review comment, thumbnail media picker and key/value traits editor, media library with thumbnails and usage counts. The old 600-line component is split into `CatalogStore` + panels/dialogs. No media delete (follow-up; backend has none).
- Reviews: code-reviewer findings fixed (action/thumbnail cells re-render when a row object is replaced; stale templates cleared on collection switch; overlapping refreshes guarded and the templates fetched once; a good thumbnail URL survives a transient error; the review queue and its badge list only items this user can act on). security: no exploitable issues; `Cache-Control: no-store` added to the viewing-URL response. Open low items: with CloudFront the URL is the permanent public delivery URL (its `expiresAt` is nominal), and the presigned GET does not pin response content type/disposition (storage allowlist and bucket `nosniff` mitigate).
- Verified: portal 60 tests + production build, full backend suite 141 run / 0 failures / 1 skipped. Not verified visually in a browser (the Chrome extension was not available).

## 2026-12-03 - CAT-08 IssuabilityPolicy port in Catalog
- New Catalog port `IssuabilityPolicy.requireIssuable(templateId, alreadyIssued)` (impl `IssuabilityService`) returning an `IssuableTemplate` snapshot (brand, collection, code, edition size, remaining editions, metadata fields). Typed rejections: `TemplateNotFoundException`, `TemplateNotPublishedException` (template or its collection not PUBLISHED), `EditionCapacityExhaustedException`. Not-published is reported before capacity.
- Decision: Catalog has no ADC knowledge, so the issuing module passes in how many editions are already issued; serial allocation stays with that module (it must be idempotent and concurrency-safe). The port has no end-user authorization of its own; the caller authorizes the issuance. Not yet consumed (A-06 does that).
- Verified: `IssuabilityServiceTest` (8 tests), `CatalogWorkflowIT` still starts the context with the new bean.

## 2026-12-03 - QA-01 Playwright end-to-end tests for the portal
- Added Playwright (Chromium) to `collectb-admin-portal` (`npm run e2e`, `e2e/`, README there): smoke tests (PKCE sign-in, catalog tabs/grids, thumbnail and large view, template details with metadata URI) and a serial workflow (create/edit collection, template validation + inline media upload to MinIO, author never offered Review, reviewer approves collection then publishes template then collection, delete with confirmation). The password comes from the gitignored `e2e/.env.local` / `E2E_PASSWORD`, never committed. Unique codes per run, so repeatable without a DB reset.
- Real-browser findings fixed: the row "More actions" button had no accessible name (label was on the wrapper; now `ariaLabel`); the review queue is sorted newest first so new items are not hidden on page 2. Learned the catalog order rule: a template is reviewed/published only after its collection is approved, and a collection is published only after a published template exists. Noted an "Invalid PrimeUI License" badge (PrimeNG 22) as task UI-01.
- Verified: 3 consecutive full runs of 8 tests passed against the dev stack; portal unit tests (64) and build pass. `.github/workflows/e2e.yml` (manual trigger, needs secret E2E_PASSWORD) was written but not run.

## 2026-12-03 - COL-01 collector status follows Identity account status
- New Identity port `CollectorAccountStatusPort` (impl `CollectorAccountStatusAdapter` in platform-api), called by `RoleAssignmentAdminService.updateUser` in the same transaction when `platform_user.account_status` actually changes. Mapping: ACTIVE->ACTIVE, DELETED->CLOSED, every other status->SUSPENDED. Users without a collector profile are ignored. Eligibility results stay point-in-time.
- Security review finding fixed: reactivating a user must not lift a collector-level hold, so `CollectorService.syncAccountStatus` restores ACTIVE only from SUSPENDED, applies SUSPENDED only to ACTIVE collectors, and CLOSED from any state (UNDER_REVIEW/CLOSED survive suspend+reactivate). Known limit: the sync fires only on a transition, so pre-existing drift is not corrected.
- Verified: `CollectorIT` +4 tests (suspend/reactivate eligibility, disable/delete, hold survives reactivation, user without profile), `CollectorAccountStatusAdapterTest`; full backend suite 153 run / 0 failures before the final guard, targeted collector suites after it. Design doc Collector gap updated.

## 2026-12-04 - Q-03 validation doc refreshed after the catalog, media, e2e and collector work
- `docs/design/mvp-architecture-validation.md` no longer claims the S3/CloudFront adapter (CAT-06) and the portal upload UI (CAT-07) are unbuilt; the media gap now describes the ticket-upload-register flow, the `content-url` endpoint, the media library (CAT-10) and the remaining open items (client-supplied `cdnUri`, untested bucket CORS, no media delete, LocalStack/MinIO only). Added the `IssuabilityPolicy` port (CAT-08, not yet consumed), the Playwright e2e suite (QA-01), and Collector as a built module in the module list. The P1 exit-criteria text now names real MFA step-up as the remaining Catalog gap.
- Decision: `docs/backlog/kanban-tasks.{md,csv,json}` "Starts in" columns are initial placement, not live status, so they were left alone; live status is the Taskbridge board.
- Verified by reading the doc against the 2026-12-02/03 entries above; docs only, no code or tests run. Left untouched: the uncommitted collector-profile changes already in the working tree (identity `CollectorRegistrationPort`, `RoleAssignmentAdminService`, platform-api `CollectorRegistrationAdapter`, `CollectorIT`), which are not part of this task.

## 2026-12-04 - COL-03 collector profile created when COLLECTOR is granted later
- `RoleAssignmentAdminService` now calls a new Identity port method `CollectorRegistrationPort.onCollectorRoleGranted` (adapter reuses the idempotent `CollectorService.createForUser`) in the same transaction as a COLLECTOR role grant, so a failure rolls the grant back. It then re-applies the user's current account status through `CollectorAccountStatusPort`, so a suspended user gets a SUSPENDED profile instead of an ACTIVE one.
- Decision: no backfill for users who held the role before this change (pre-release, no deployed data). An existing profile is kept untouched.
- Verified: `CollectorIT` 26 tests (+3: profile created from display name, existing profile kept, suspended user gets suspended profile) and `RoleCatalogIT` pass, 0 failures; full suite not re-run. The code was written in an earlier session that did not commit it; this session reviewed the diff, ran the tests and committed it.

## 2026-12-04 - D-02 ADC state machine and naming decided
- The owner chose Option B (message on the D-02 board task): three orthogonal fields, `issuance_status` (PENDING_ISSUANCE, ISSUED, ISSUANCE_FAILED, CANCELLED), `mint_status` (NOT_SUBMITTED, SUBMITTED, CONFIRMED, FAILED) and `asset_status` (ACTIVE, FROZEN, REVOKED, BURNED), each with plain enums, a `transition()` guard and a CHECK constraint. Closes decisions 2 and 11 for the ADC.
- Written into the validation doc as a transition table with who triggers each transition, covering ADC, ownership record, token, wallet, registry entry and passport (non-ADC objects keep the source states until D-03/D-04/D-05). Assumption to confirm: Collection keeps the implemented states and `PAUSED` stays out of the MVP; cancel and retry rules stay with D-01.
- Docs only, nothing run. Unblocks A-01 (module skeleton) once merged.

## 2026-12-04 - COL-02 admin suspend / reinstate / close for collectors
- New admin endpoints `POST /api/v1/admin/collectors/{id}/suspend|reinstate|close` (required reason, max 1000, trimmed) and `GET .../status-history`. New permissions `COLLECTOR_PROFILE:SUSPEND_ANY` (suspend and reinstate) and `COLLECTOR_PROFILE:CLOSE_ANY`, seeded to PLATFORM_ADMIN only. Transitions: ACTIVE->SUSPENDED, SUSPENDED->ACTIVE, close from ACTIVE/SUSPENDED/UNDER_REVIEW; CLOSED final; illegal transitions 409, bad reason 400, authorization runs before the lookup.
- Decisions (architect defaults, user said go ahead): `collector.suspension_source` (IDENTITY/ADMIN) so an Identity reactivation never lifts an admin hold, and an admin cannot reinstate an Identity-sourced suspension; reinstate requires the Identity user to be ACTIVE (new `CollectorIdentityStatusPort`, adapter in platform-api over `PlatformUserStatusService`); admin actions do not write Identity (a closed collector can still log in); row lock (`PESSIMISTIC_WRITE`) serialises admin changes and the COL-01 sync; interim append-only `collector_status_change` table (admin and sync changes, no FK on the actor) until D-11 settles the Audit module. Schema edited in place (003-collector.xml, 005-seed-identity.xml).
- Verified: new `CollectorStatusChangeIT` (20 tests: allowed/forbidden/unauthenticated callers, validation, transitions, sync interplay, history rows) and the full backend suite (172 run / 0 failures / 1 skipped before the last five tests were added; `CollectorIT` + `CollectorStatusChangeIT` re-run after: 46, 0 failures). code-reviewer and security reviews: no blockers or exploitable issues; fixed the UNDER_REVIEW doc wording, a weak unauthenticated test and coverage gaps. Not exercised in the portal (no UI for this yet). Open (low, product decisions): a collector can still sign in after an admin close or suspend; close has no MFA step-up; an admin cannot place a hold on an Identity-suspended collector, so a later Identity reactivation restores it; notification of the collector is out of scope.

## 2026-12-04 - D-01 edition reservation and serial allocation decided
- The owner accepted the recommended policy on the D-01 board task: limited editions use a pre-allocated `edition_serial` pool (`FOR UPDATE SKIP LOCKED`, reserve at PENDING_ISSUANCE, release on cancel, never reuse a confirmed serial); open editions use an atomic counter and may leave gaps. Closes decision 1.
- Also decided: a failed issuance keeps its serial for a retry and releases it only on cancel; cancel by issuer, brand admin or platform operator while mint is NOT_SUBMITTED, never the collector; retry only if no confirmed token exists; edition size is immutable after approval. Permission keys for cancel stay with D-06; the pool-vs-counter size threshold is left to A-02.
- Docs only, nothing run. Unblocks A-02, A-04 and A-05 (with D-02 already done).

## 2026-12-04 - A-01 collectb-adc module skeleton
- New Maven module `collectb-adc` (packages `com.example.collectb.adc.{entity,model,repository,service,web}`, each with a `package-info.java` so the layout is tracked), registered in the reactor pom, the dependency management and as a dependency of `collectb-platform-api`. Mirrors `collectb-collector`'s dependencies; no entities, tables, endpoints or behavior yet, so it owns no tables.
- Decision: no compile-time dependency on other bounded-context modules; template, brand-authority and collector-eligibility checks will arrive through ports with adapters in platform-api (A-06 to A-08). Unused starter dependencies are kept so A-02/A-03 can add entities without touching the pom again.
- Verified: `./mvnw -q compile` and `./mvnw -q -DskipTests install` pass; the Spring context still starts with the new module (`SeedDataContextIT`). CLAUDE.md module table and the validation doc updated.

## 2026-12-04 - A-02 ADC, edition serial and edition counter schema
- New changelog `008-adc.xml` (registered in the master): `adc` with the three D-02 status columns, CHECKs (including cross-field backstops), `version` and `unique(template_id, serial)`; `edition_serial` pool and `edition_counter` per D-01. Cross-module references are real FKs with `ON DELETE RESTRICT`; the idempotency key stays in A-05.
- Decisions (architect questions answered with the recommended option under the owner's standing permission): cancel is also allowed from `ISSUANCE_FAILED` so an abandoned failure releases its serial (enforced in A-03); pool-vs-counter threshold 100000 (gaps accepted above it); template approval and pool creation share one transaction via a Catalog port (A-04); unlimited templates are a later Catalog change.
- Verified: new `AdcSchemaIT` (7 tests: defaults, duplicate serial rejected, FK and positive-serial checks, every enum value in a legal row and unknown values rejected, cross-field rules, pool status/adc pairing, counter bounds) passes. Full suite not re-run.

## 2026-12-04 - A-03 ADC entity, status enums and transition guard
- `collectb-adc` now has the `Adc` entity (plain-UUID references, `@Version`, no public setters, `Adc.pending(...)` factory), the enums `IssuanceStatus`, `MintStatus`, `AssetStatus` (each with its allowed-next table), `EditionSerialStatus`, `AdcStateField`, `AdcTransitionException` and a bare `AdcRepository`. One guard method per field (`transitionIssuance/Mint/Asset`) checks the edge table, then the cross-field rules; the DB CHECKs from A-02 back it up.
- Decision (recommended option, owner's standing permission): `ISSUANCE_FAILED` may be retried (back to `PENDING_ISSUANCE`, clearing the reason) or cancelled (releasing the serial), and cancel is allowed when `mint_status` is `NOT_SUBMITTED` or `FAILED`; the D-02 table in the validation doc now says so. Mint moves only while pending, asset moves only once issued.
- Verified: `AdcTransitionTest` (11 unit tests: all 16 pairs for each of the three fields against hard-coded edges, cross-field rules, retry walk, unchanged-on-reject) and `AdcPersistenceIT` (2) pass; full backend suite 197 run / 0 failures / 1 skipped before the review fixes (the guard now also rejects a null target and an over-long reason, with tests).

## 2026-12-04 - A-04 Concurrency-safe serial allocation
- `EditionAllocationService` in `collectb-adc` (provision, claim, attach, confirm, release per D-01), Catalog port `TemplateApprovalHook` called in the approval transaction with `TemplateApprovalEditionAdapter` in platform-api, so approving a template provisions its pool (or counter above the 100000 threshold, `collectb.adc.edition.pool-max-size`).
- Found while building it: the A-02 unique constraint on `(template_id, serial)` would block reusing a released serial, so it is now a partial unique index excluding `CANCELLED` ADCs (A-02 amended in place; pre-release rule).
- Verified: `EditionAllocationIT` (10 tests, incl. 40 threads racing a 10-serial pool and a 10-cap counter: exactly 10 unique serials, the rest sold-out; release/reuse, confirmed never reused, failed keeps serial, rollback frees it, idempotent provisioning, threshold), `AdcSchemaIT` and `CatalogWorkflowIT` (pool of 1000 provisioned on approval). A-04 is not on the Taskbridge board.

## 2026-12-04 - A-05 Issuance request table with idempotency key
- New changeset `008-05-issuance-request`, entity `IssuanceRequest`, `IssuanceRequestService.register` (atomic insert-if-absent on `(brand, actor, key)`, fingerprint check) and `IdempotencyKeyConflictException`. Status is only RECEIVED/ACCEPTED/REJECTED; the ADC owns issuance progress so the two cannot drift.
- Verified: `IssuanceRequestIT` (6 tests: same key and payload returns the same request, changed payload rejected without effect, key scoped to the actor, 20 concurrent retries create one row, key validation, outcome recording and CHECKs). A-05 is not on the Taskbridge board.

## 2026-12-04 - A-06 Adapter: validate template is issuable
- ADC-side port `IssuableTemplatePort` (+ `TemplateNotIssuableException` NOT_FOUND/NOT_PUBLISHED) with `IssuableTemplateAdapter` in platform-api over Catalog's `IssuabilityPolicy`; returns template id, brand id and edition size. It passes `alreadyIssued=0` on purpose: capacity is enforced exactly by `EditionAllocationService`, not by a count.
- Verified: `IssuableTemplateIT` (3: published ok; DRAFT, READY_FOR_REVIEW, APPROVED, RETIRED template and a draft collection rejected; unknown template). A-06 is not on the Taskbridge board.

## 2026-12-04 - A-08 Collector eligibility in the issuance transaction
- ADC-side port `IssuanceRecipientPolicy.requireEligible` with `IssuanceRecipientAdapter` over `CollectorEligibilityPolicy`: unknown collector raises `RecipientNotFoundException`, existing but ineligible raises `RecipientIneligibleException` carrying the reason. The result is point-in-time, so A-12 must call it inside the issuing transaction.
- Verified: `IssuanceRecipientIT` (eligible, unknown, suspended, ineligible). A-08 is not on the Taskbridge board.

## 2026-12-04 - A-09 OwnershipRecord entity and ledger service
- Changeset `008-06-ownership-record`: append-only intervals with a partial unique index (one open interval, `valid_to IS NULL`, per ADC) and CHECKs tying status to open/closed and `valid_to >= valid_from`. `wallet_id` has no FK yet because custody is not built. `OwnershipRecord` only allows a single `close`; `OwnershipLedgerService` provides `openInitial`, `transfer` (close as TRANSFERRED + append, locking the open row), `closeWithoutSuccessor`, `currentOwner` and `history`.
- A transfer whose timestamp is earlier than the interval it closes is rejected, so callers pass the transaction's own time.
- Verified: `OwnershipLedgerIT` (8: single open owner enforced by the database, transfer closes and appends, closed interval cannot be reclosed, close without successor, DB checks, 8 concurrent transfers leave exactly one open interval). A-09 is not on the Taskbridge board.

## 2026-12-04 - A-11 RegistryEntry creation at issuance
- Changeset `008-07-registry-entry`: one entry per ADC (`uq_registry_entry_adc`), status REGISTERED/DISPUTED/REVOKED/SUPERSEDED, `authenticity_hash` constrained to 64 lowercase hex characters (SHA-256; the hash input and canonical form wait for D-04 and A-10). Entity `RegistryEntry` (factory `register`) and `RegistryEntryRepository`; status transitions are left to the flows that need them.
- Verified: `RegistryEntryIT` (4: one entry per ADC, duplicate rejected, hash format enforced in entity and database, every status accepted). A-11 is not on the Taskbridge board.

## 2026-12-05 - Pack purchase epic (E13) and PK-01 slot model
- Design discussion with the owner defined the primary pack purchase flow: pack definitions with slot rules, checkout hold with expiry (configurable per brand), fill on confirmed payment, sealed and transferable packs, one mint batch per pack, mock payment provider first, refund only for sealed packs still owned by the buyer. Created Taskbridge epic E13 (PK-00 to PK-62, 29 tasks; PK-00 holds the full summary) and saved the decisions to memory.
- PK-01 decided by the owner: fixed counts per slot for the first version, no duplicates in a pack, makeup shown to collectors before purchase; recorded as "Decision PK-01" in `docs/design/mvp-architecture-validation.md`. No code changed; PK-07 will write the full flow into the design docs.

## 2026-12-05 - PK-03 module placement for pack purchase
- Architect review, then owner decision: two new modules, `collectb-pack` (pack definitions, review lifecycle, offerability) and `collectb-commerce` (hold, payments, settlement, payout ledger, orchestration, `PaymentPort` with the mock adapter); `collectb-adc` gains pack instances and bulk serial reservation; `collectb-brand` gains versioned commercial terms; batch-mint port may sit in adc until B-01. Recorded as "Decision PK-03" in `docs/design/mvp-architecture-validation.md`.
- Not done: CLAUDE.md module table and scope note still to be updated once the owner agrees. No code changed.

## 2026-12-05 - CLAUDE.md updated for pack purchase scope
- Added `collectb-pack` and `collectb-commerce` (both marked planned, E13) to the module table, noted brand's planned commercial terms, and recorded the scope exception: primary pack sales are in scope, resale/listings/trading stay deferred. Done at the owner's go-ahead per PK-03.

## 2026-12-05 - PK-02 brand commercial terms
- Owner decided (recommended options): hold duration default 10 minutes (range 5-30), platform fee as a percentage of gross with the platform paying provider fees, monthly payouts with a minimum threshold and 14-day reserve, platform-admin-only edits, versioned with effective dates, per brand only. Recorded as "Decision PK-02" in `docs/design/mvp-architecture-validation.md`.
- Fee percentage, threshold amount and payout currency stay to be set from the brand contract; to revisit with PK-60 and PK-06. No code changed.

## 2026-12-05 - PK-04 sealed pack representation
- Owner decided (recommended options): ADCs, ownership and tokens exist from payment while a pack record gates visibility; tokens minted with placeholder metadata and a salted issuance hash, revealed once on open and then frozen; sealed pack transfer is one atomic ownership change with the chain batch pending; nobody sees sealed contents except the audited break-glass role. Recorded as "Decision PK-04" in `docs/design/mvp-architecture-validation.md`.
- Impacts B-06 (one-time reveal in the contract interface) and D-04/A-10 (per-ADC salt in the hash format); D-04 and D-05 are still open and must stay consistent. No code changed.

## 2026-12-05 - PK-05 refunds and chargebacks
- Owner decided (recommended options): refunded serials are retired (gap, per D-01), tokens burned with registry entries REVOKED and ADCs voided, platform bears chargeback losses for the MVP with the disputed ADCs frozen, refund order is ledger void then payment refund then asynchronous chain burn, provider fees on refunds borne by the platform. Recorded as "Decision PK-05" in `docs/design/mvp-architecture-validation.md`.
- Open: consumer-law withdrawal rights (PK-06) and the provider's chargeback process (PK-60); a voided-ADC status must be added to the D-02 state machine when PK-35 is built. No code changed.

## 2026-12-05 - PK-06 legal and compliance scope for pack sales
- Owner decided: launch market United States, the platform is the seller of record, collectors confirm age and a configurable country/state block list applies at checkout (new board task PK-63), and a lawyer is consulted before production payments (PK-61 stays gated on that sign-off). Recorded as "Decision PK-06" in `docs/design/mvp-architecture-validation.md`, including a table of questions for counsel (chance/sweepstakes law, sales tax, money transmission, digital-asset regulation, consumer rules, disputes) from general knowledge, not legal advice.
- PK-06 stays open (blocked) until counsel answers. Seller recorded on every transaction (PK-30). No code changed.

## 2026-12-05 - PK-60 payment provider research
- Web research on Stripe (Connect), Adyen for Platforms, Checkout.com, PayPal/Braintree, merchant-of-record services and high-risk processors, recorded as "Research PK-60" in `docs/design/mvp-architecture-validation.md`. Main finding: acceptance is the risk (NFTs, chance-based prizes, tokenized goods), not the integration; Stripe's separate-charges-and-transfers model fits the decisions already taken (platform as seller of record, platform bears provider fees and chargebacks).
- Recommendation, not a decision: approach Stripe first with a precise written business description and ask for approval, talk to a second acquirer in parallel, keep the mock until PK-06 is answered. All claims need written confirmation from the providers; vendor figures are unverified. No code changed.
- Owner chose to approach Stripe first (2026-12-05); the provider is not final until Stripe answers in writing and counsel signs off (PK-06). Who contacts Stripe, the second acquirer and the high-risk fallback remain open.

## 2026-12-05 - PK-07 pack purchase flow in the design doc
- Added "Pack purchase (epic E13)" under the sequence flows in `docs/design/mvp-architecture-validation.md`: a sequence diagram of offer, hold, pay, fill and mint batch; the rules across it (hold, idempotency, provider calls, money, sealed); open, transfer and refund summaries; state machines for pack definition, purchase order, payment attempt, pack instance, edition serial, mint batch and payout accrual; the divergence from the source design; a lifecycle-table row and a Contents link.
- Five points to settle were found while writing: the PK-04 sealed-pack transfer (ledger first, chain pending) conflicts with the existing "never change ownership before confirmation" transfer note; holds reserve serials before ADC rows exist (D-01 schema impact); a `RETIRED` serial status; ADCs stay `PENDING_ISSUANCE` until the batch confirms, which affects refund timing (D-02); mint batch versus per-ADC records. Docs only, no code changed; the Mermaid diagram was not rendered.
- Owner settled two of the five points (2026-12-06): a sealed pack transfer moves the ledger first with the chain following (allowed while the mint batch is pending), and a refunded serial is retired only once its mint was submitted (earlier refunds follow D-01 and return the serial). The other three points stay open for their build tasks.

## 2026-12-06 - R-05 collector portal skeleton
- Added `collectb-collector-portal` (Next.js 16, React 19, oidc-client-ts, Vitest): server-rendered public landing, `/sign-in`, `/callback`, authenticated `/home` with sign out, and `/choose-portal`. Design tokens live in `globals.css`. `next.config.ts` proxies `/api /oauth2 /login /logout /.well-known` to the API so no CORS is needed; the app therefore uses `/sign-in`, not `/login`. The scaffold's `cacheComponents`/`partialPrefetching` flags were dropped (client-side auth pages, nothing to cache).
- `Oauth2ClientSeeder` now seeds a second public PKCE client `collectb-collector` (redirects on :3001), each client only if absent; `CollectorOauth2ClientIT` covers it. After sign-in `/api/v1/me` roles decide the portal (brand-only to the brand portal, both roles choose once and it is remembered).
- CI job `collector-portal` (lint, test, build), `dev.ps1` starts it on :3001, CLAUDE.md and the portal README document commands and redirect URIs. Verified: lint, 5 Vitest tests and `npm run build` pass. The new IT could not run locally (Docker Desktop not running); it relies on CI.

## 2026-12-08 - R-06 collector sign-up and profile page

- The collector portal gains a public `/register` page over the existing `POST /api/v1/auth/register` and a read-only `/profile` page over `GET /api/v1/collectors/me`; the signed-in guard moved into `useSession`. No backend changes.
- The access token returned by register is ignored on purpose: sign-in stays Authorization Code + PKCE only. The form's 8-character minimum is a browser hint, not a policy; the server only rejects a blank password.
- Review fixes: "Sign in" after sign-up ends any earlier server session first, and the form cannot be submitted natively (before hydration) with the password in the URL.
- Verified: lint, 13 Vitest tests, `npm run build`, and a browser run (sign-up, duplicate-email error, sign-in, profile, sign-up while signed in).
- Pre-existing backend gaps to close before sign-up is public: no email verification while roles are granted by typed email, no rate limiting, no server-side password policy, email enumeration, and sign-in rejects an email typed with capitals. Also found: on `127.0.0.1:3001` a first sign-in asks for the password twice, because the post-login redirect goes to `localhost:8080`, which does not have the session cookie.

## 2026-12-08 - R-07 sign-in ignores the case of the email

- Sign-up stored emails lowercased while login, and role grants by email, matched them exactly, so `Ada@x.com` was rejected. `PlatformUserRepository.findByEmail` now compares `lower()` on both sides, which also stops a case variant of an existing account being created.
- Done in the lookup rather than by lowercasing input because a dev seed user is stored with a capital letter. Verified: `AuthControllerIT` (login with capitals, case-variant register rejected).

## 2026-12-08 - R-08 one password entry when signing in through a portal proxy

- After the login form the API redirected to the saved `/oauth2/authorize` request with the host it had seen (`localhost:8080`), which behind the collector portal on `127.0.0.1:3001` has no session cookie. `SameOriginRedirectStrategy` now sends path and query only; chosen over trusting `X-Forwarded-*` headers, which would need a trusted-proxy setup. `jakarta.servlet-api` added to Identity as `provided`.
- Verified: full backend suite (241 tests; one earlier run died in a JDK 27 VM crash), and in the browser one password entry on both portals. Security review: no open redirect or session issue. Follow-up suggested: a unique index on `lower(email)` to back the R-07 lookup.

## 2026-12-08 - Collector app delivery plan

- Added `docs/design/collector-app-plan.md` and `collector-app-plan.html` (interactive web and mobile mock-ups, centred on a visual collection view; also published as a private page).
- Owner approved moving public verification after pack purchase (changes the D-12 order) and asked for board cards for every topic: R-09 to R-26 created, R-04 narrowed to verification.
- Docs and board only, no code. The 15-minute session concern comes from reading the config and was not tested.

## 2026-12-08 - Q-02 design-doc inconsistencies settled

- All 12 items in Appendix C of the design doc are now marked: 11 resolved from the code and recorded decisions (D-02 among them), and "who may issue" deferred to D-06.
- The body of the design doc and of the `.docx` was updated to match (ADC state fields, collection states, upper-case permission keys, eligibility checked before ADC creation, Java 27, post-MVP store uses). No code changed.
- Verified: every scripted edit matched in both files and the `.docx` XML parses; the `.docx` was not opened in Word.

## 2026-12-08 - PK-10 pack definition schema and entities

- New module `collectb-pack` with `pack_definition`, `pack_slot` and `pack_slot_template` (`009-pack.xml`), entities and repositories. Money is integer minor units plus an ISO currency; templates and brands are referenced by id only. No services or API yet (PK-11, PK-12).
- Choices to confirm: a slot's explicit template pool is authoritative and `rarity` is only a label; one template may appear once per pack, not once per slot; price must be above zero; an empty sale bound means open.
- Verified: full backend suite, 247 tests (6 new); one earlier run died in a JDK 27 VM crash. For PK-11: check pool templates are published and the pack's brand's, and bump the definition version on slot or pool edits.

## 2026-12-08 - R-01 collector Vault list API

- `GET /api/v1/collectors/me/adcs?page&size` (size 1-100, default 20) lists the ADCs the signed-in collector holds now, newest first. It reads the ownership ledger on every call (no stored `VaultItem` table); `collectb-platform-api` composes the ADC query with template name and rarity from Catalog. No collector id is accepted, and a suspended collector can still see what they hold.
- Constraints for later work: ADCs of a sealed pack have open ownership from payment, so the pack tasks must hide them from this query until opened; cancelling an issuance must close its ownership interval.
- Verified: full backend suite (247 tests, then `VaultIT` again with 7 after review fixes), run with `-XX:TieredStopAtLevel=1` after repeated JDK 27 VM crashes. Security review: no authorization or cross-collector leak. Noted, not changed: `CollectorActor` fails with a 500 for a session-cookie (non-token) caller.

## 2026-12-08 - R-27 sixty demo Pokemon templates

- `catalog-demo.sql` adds a `KANTO-DEMO` collection with 60 published templates over six rarity levels (no artwork; sample values) and provisions edition serials for both demo collections, since seeded templates skip approval.
- The demo changelog now runs after `009-pack.xml` because it writes `edition_serial`. Existing local databases need a reset (`scripts/dev.ps1 -ResetDb`).
- Verified: full backend suite, 255 tests, 0 failures, 1 skipped, including the new check in `DevSeedCatalogIT`.

## 2026-12-08 - R-11 collector portal UI foundation

- Shared pieces in `collectb-collector-portal/src/components/`: `AppShell` (top bar; bottom tab bar on a phone), `CollectibleCard` and `CollectibleGrid`, and `Loading`, `EmptyState`, `ErrorState`. The existing pages use them; new rarity, waiting and danger tokens in `globals.css`.
- Navigation lists only pages that exist (Collection, Profile). The card is not on a page yet (R-15), and the mock-ups' display font is not shipped, so headings use the system font.
- Verified: 18 Vitest tests, lint, build, and browser screenshots at 375 px and desktop width with no horizontal overflow (card checked on a temporary page).

## 2026-12-08 - R-10 public brand endpoints no longer expose licensing details

- `GET /api/v1/brands` now returns only `brandId`, `brandCode`, `name` and `description`. `GET /api/v1/brands/{id}` returns the same to everyone except that brand's members and `PLATFORM_BRAND:MANAGE` holders, who still get the full record (the brand portal needs `licenseStatus`). The check is a `BrandDetailsPolicy` port in Brand, implemented in `collectb-platform-api`.
- Not changed: the public list still includes brands in every license state. Whether unlaunched brands should be listed is an open product question.
- Verified: full backend suite (256 tests) and the portal's `catalog-smoke` browser tests against the restarted API. Security review: no remaining leak. It flagged, unverified and pre-existing, that revoked brand grants may survive a token refresh.

## 2026-12-08 - QA-02 flaky media upload dialog test

- `media-upload-dialog.spec.ts` waited a fixed 20 ms for the dialog to hash the file before expecting the upload request, which failed on a busy CI runner. It now waits for each request. Test-only change.
- Verified: 64 admin portal tests pass, also with hashing slowed by 300 ms.

## 2026-12-08 - R-09 collector stays signed in past the 15-minute token

- Reproduced: the authorization server issues no refresh token to a public client, so the collector portal's silent renewal had nothing to use. It now repeats the code flow with `prompt=none` in a hidden frame on the login session (back to `/callback`); PKCE-only sign-in is unchanged and no refresh token is stored in the browser.
- Because that session can renew indefinitely, token issue now re-reads the account: a suspended user gets `invalid_grant` and revoked grants are left out of new tokens (cookie-authenticated calls still use the sign-in-time principal, as before). `prompt=none` requests are no longer saved as the post-login target.
- Verified: backend suite (259 tests), 17 portal tests, lint, build, and a browser run (renewal before and after expiry, back to sign-in when the session ends). Open: no absolute session lifetime; the admin portal has no refresh token either and reloads the page about every 11 minutes (seen in the browser, not changed).

## 2026-12-08 - Brand commercial terms (PK-40)

- Brand now owns versioned commercial terms (`brand_commercial_terms`): platform fee, payout schedule, currency, threshold, reserve and checkout hold. Commerce reads them through `BrandCommercialTermsPort.termsAt(brandId, instant)` and must keep a snapshot of what it used.
- A brand without a contract version gets the PK-02 defaults (10-minute hold, monthly payout, 14-day reserve) with fee, currency and threshold left empty, so no caller can mistake them for zero. Platform admins add versions; a brand's own admins read them.
- Choices made while building: fee stored in basis points; payout schedules are `WEEKLY` and `MONTHLY`; every contract version states fee, currency and threshold; versions cannot be backdated. The security review led to strict input (no unknown fields or fractions), rejecting codes without a minor unit, and a 409 on a duplicate race. Verified by the full backend suite (258 tests, `BrandCommercialTermsIT`).

## 2026-12-08 - Public catalog reads for collectors (R-13)

- New anonymous, read-only routes under `/api/v1/catalog`: active brands, their released collections, published templates and artwork. `mediaUrl` is a path on this API that checks visibility again and redirects to storage.
- One fail-closed rule, to be confirmed by the owner: brand license `ACTIVE`, collection `PUBLISHED` with its release started, template `PUBLISHED`. Retired content is hidden, so owners of retired items need their own read later (R-15).
- Known limits: the redirect shows the uploaded file name; behind CloudFront the delivered URL is unsigned and permanent; no rate limit yet; `GET /api/v1/brands` still lists brands in every license state. Verified by the full backend suite and `PublicCatalogIT`.

## 2026-12-08 - Payment port, mock provider and money records (PK-30)

- New module `collectb-commerce`: `PaymentPort`, a mock provider (success, failure, delayed, duplicate, out-of-order) and the `transaction`, `payment_attempt`, `payment_webhook_event` and `settlement_record` tables. No endpoint yet; the webhook comes with the real adapter (PK-61).
- Each provider event is applied once and judged by the state already reached, never by timestamps. Money reported for a closed sale is flagged `CONFLICT` and kept on the attempt so it can be refunded. The mock starts only under the development or test profile.
- Defaults for the owner to confirm: seller `COLLECTB_PLATFORM`; price excludes tax (not computed yet); a brand without a contract cannot sell; the platform fee rounds down. Verified by the full backend suite (283 tests); the concurrency test and the security review each found a defect that is fixed.

## 2026-12-08 - dev.ps1 builds before every API start

- It only built when `collectb-catalog` was missing from the local Maven repository, so the new commerce module broke the start and changed modules could run stale.
- It now builds with JDK 27 whenever it is about to start the API (one retry on a JVM crash); a running API is left alone. `-Rebuild` is accepted but unused.
- Verified: started with the installed commerce module removed and no `JAVA_HOME`; a second start left the running API as it was.

## 2026-12-09 - Seed artwork for the Kanto demo templates
- Added five Base Set scans from `C:\Assaf\images` (Venusaur, Blastoise, Pikachu, Zapdos, Mewtwo) to `resources/dev-seed/`, with `media_asset` rows in `catalog-demo.sql` (asset id `33333333-0000-0000-0000-000000000<dex>`) linked to their Kanto templates; Kanto Charizard reuses the Celebrations artwork. The other 54 templates still have none (no images yet); adding one is a PNG plus one row in the SQL list.
- `DevSeedMediaUploader` now uploads every brand `media_asset` row whose file name is bundled under `dev-seed/` (was one hard-coded asset), isolating failures per image. Tests: `DevSeedMediaUploaderTest` (multi-image, partial failure, unbundled row skipped) and `DevSeedCatalogIT` (every row matches its file's checksum and size, template links).
- Verified: both test classes pass; `dev.ps1 -ResetDb` uploaded the five objects to MinIO and 7 of 61 templates now carry artwork. Not tracked on the Taskbridge board.

## 2026-12-09 - Artwork for the remaining 54 Kanto templates
- Downloaded 600x825 card scans (the resolution of the six supplied images) from the TCGdex image host: Base Set, Jungle and Fossil cards matched by Pokemon name (lowest card number when several), Mew from the Wizards Black Star promo (it is not in those sets). Bundled under `resources/dev-seed/` (about 20 MB) with `media_asset` rows (SHA-256, size) in `catalog-demo.sql`; every Kanto template now has artwork.
- `DevSeedCatalogIT` now expects 60 media rows, no Kanto template without artwork, and each template linked to a file named after its Pokemon (Charizard deliberately reuses the Celebrations art).
- Verified: seed tests pass (9); `dev.ps1 -ResetDb` uploaded 54 objects with no failures, MinIO holds 59 seeded objects and 61 of 61 templates have a media asset. Not tracked on the Taskbridge board.

## 2026-12-09 - Pack-opening prototype (R-12)
- Throwaway page `/prototype/pack-opening` in the collector portal (public, noindex, not in the navigation): a sealed pack that tears open, five face-down cards that flip one by one with a rarity glow, then a summary grid. Cards are drawn at random from the public catalog (the seeded Kanto set with its artwork) and fall back to invented cards when the catalog is unreachable; nothing is bought, saved or sent.
- Animation approach tried: CSS transforms and opacity only (keyframes, a 3D flip), no library, so nothing is added to the bundle. A frame meter records fps, the 95th-percentile and worst frame time and the number of choppy frames, and the result panel assembles them with the device details into text to copy onto the board card. Reduced motion is respected (device setting, or forced from a selector for testing): no tear, shake, flip or glow fade, states change instantly.
- Pack look and tear: a crimped foil booster (idle float and sheen) that tears along a jagged line in three pieces, left to right, with a flash of light and a card rising out of the opening before the pack drops away (about 1.1 s). Still only transforms and opacity, so the phone measurement stays meaningful.
- Verified: portal tests (36), type check, lint and production build; clicked through at phone size with real artwork and with reduced motion in the browser (found and fixed a dark-on-dark caption and a collapsed summary grid). NOT done: the trial on a real mid-range phone (acceptance criterion 1), so the animation choice stays provisional until that result is recorded on R-12.

- R-12 prototype, second pass: the pack is a foil booster with grain, crimped ends, a holographic sheen and a window showing a featured card's real artwork and the collection name. The tear follows the finger (a horizontal drag sets one CSS variable that moves the three strips; let go early and it springs back, past half and it finishes); a tap tears it automatically. The cards then fan out face down and are picked one by one: the pick lifts large, turns over, and goes back into the fan face up. Still transforms and opacity only. Verified: 38 portal tests, lint, build, and clicked through at phone size.

- R-12 prototype, Three.js variant at /prototype/pack-opening-3d (the CSS one stays at /prototype/pack-opening for comparison): a WebGL foil pack (canvas-drawn texture with the featured card's art, metallic material, room environment lighting) sways idle, spins three turns on tap, the top strip rips off with a flash, then it fades out and the CSS card fan stays. Adds the three and @types/three dependencies. WebGL is not testable in jsdom, so the page test mocks the scene; the spin was verified in the browser by reading the rotation (3.00 turns by 2.3 s). Not yet measured on a real phone, which is the R-12 question.

- R-12 3D prototype, more realistic rip: the pack and the strip are cut along one shared jagged edge (alpha-masked textures with a bright foil fibre along the tear), and the strip is a 64-column sheet bent every frame so the torn part curls up and over as the tear travels left to right over 1.3 s, with the pack pulled around by the hand, a flash, then the strip is flung off and fades before the pack does. Verified frame by frame in the browser at phone size with a temporary time-scrub hook (removed); 40 tests, lint and build pass.

- R-12 3D prototype, charged backdrop: 150 twinkling sparkles that swirl in faster and tighter as the spin builds, a golden glow that swells and pulses behind the pack, shooting stars (now and then at rest, a shower during the spin), and at the rip an explosion of 220 sparks plus a shock ring. All additive-blended Points/planes in the same WebGL scene; the canvas is now wider (capped to the viewport) with a radial mask so nothing stops at a hard edge; reduced motion keeps a still, dim version. Verified in the browser at phone size with a temporary scrub hook (removed); 40 tests, lint and build pass. Frame rate on a real phone is still unmeasured.

## 2026-12-09 - R-12 prototype: the 3D pack is now the only version
- Decided after comparing the two: the Three.js pack (spin, peeling rip, sparkle backdrop, burst) is the prototype; the CSS-only pack and its drag-to-tear are removed. /prototype/pack-opening now serves the 3D page (the /prototype/pack-opening-3d route is gone); the CSS fan of cards and the card reveal stay, and the shared stylesheet is trimmed to what they use.
- The R-12 phone trial and the final animation choice are still open on the board card; the approach under trial is now Three.js only.
- Verified: 36 portal tests, lint, build, page loads at /prototype/pack-opening.

## 2026-12-10 - Dev seed Vault for the seeded collector (R-14)

- New dev-seed changeset `012-seed-adc-demo.xml` gives `omri@example.com` nine ADCs (one pending) with open ownership records and matching edition serials, so the Vault and the coming R-15 gallery have data.
- The ADCs bypass issuance and chain, and have no registry entries because the authenticity hash belongs to the issuance flow (D-04); a future reconciliation job must tolerate the pending row.
- Verified by `DevSeedVaultIT`, the extended `SeedDataContextIT` (nothing seeded under baseline) and the full backend suite.

## 2026-12-10 - My collection gallery and item detail (R-15)

- `/home` in the collector portal is now the gallery from the mock-ups: artwork cards with rarity frames, foil and pointer tilt (off for touch and reduced motion), rarity filter, and an item detail (`?item=`) that is a side panel on wide screens and its own screen on a phone. Anything not issued and active reads as "Confirming" or its real state, never as issued.
- Artwork uses the public catalog media route, so a retired template or hidden brand shows a lettered placeholder even to its owner (to settle with R-22). The six catalog rarity names map onto the four frame tiers; the filter lists the names actually held.
- API: the Vault item now carries `editionSize`.
- Verified: 63 portal tests, lint, build, `VaultIT` and `DevSeedVaultIT` (9), and clicked through as the seeded collector at desktop and phone width. Reduced motion is covered by a test and CSS, not seen in a browser.

## 2026-12-12 - D-03: sandbox custody and blockchain adapters

- Owner chose sandbox adapters only for the MVP; finality is N configurable confirmations (sandbox default 3, picked while writing), and Polygon Amoy comes before any public launch.
- Documentation only.

## 2026-12-12 - D-04: mint proof plus Merkle checkpoints

- Owner chose two hashes at mint and periodic Merkle checkpoints for later passport versions; SHA-256 over canonical JSON, keccak256 for the tree, default cadence daily.
- Flagged for A-10 and B-06: the initial passport hash of a sealed ADC must not reveal its template.

## 2026-12-12 - D-05: one platform wallet per collector

- Owner chose one platform-managed wallet per collector, created at first issuance, with platform-only transfers and a schema ready for more wallets.
- The sealed-pack rule (ledger first, chain follows) stays as the stated exception.

## 2026-12-12 - D-07: Postgres outbox, visibility and retention

- Owner chose a Postgres outbox with an in-process poller, at-least-once delivery and 30-day purge of published rows, with a visibility matrix per audience.
- Audit retention period is still to be confirmed with legal.

## 2026-12-12 - PK-11: pack definition lifecycle and validation

- Draft, independent review, approve, publish and retire, with MFA for review, publish and retire, content frozen after approval, and withdrawal of an unpublished approval (owner decision). Max 50 cards, USD only.
- Seeded `PACK:*` permissions; templates, brand and stock are reached through ports. Publish checks stock as a snapshot only, so checkout must re-check.
- Reviews found no major defect. Known limit shared with Catalog: an earlier editor can approve after someone else saves.

## 2026-12-12 - PK-12: pack definition REST API

- Brand-scoped endpoints under `/api/v1/brands/{brandId}/packs`; another brand's pack is not found, and fractional prices or counts are refused instead of truncated.
- Verified: full backend suite, 308 tests (1 skipped), including brand isolation and the role matrix in `PackApiIT`. No portal screens yet (PK-13).

## 2026-12-12 - Loop instructions with auto-merge

- Added `.claude/loop.md`, so a bare `/loop` works the current epic and merges its own pull requests when checks and reviews are clean (owner decision, to stop the loop waiting on merges).
- It never auto-merges changes that weaken security, and skips blocked cards instead of waiting. Not run yet.

## 2026-12-12 - Loop merges into a release branch

- Owner wants to validate before `master`: `/loop` now branches from and merges into `release`, keeps one `release` to `master` PR open and never merges it.
- CI also runs on pushes to `release`. Cards stay in `review` until `release` reaches `master`.

## 2026-12-12 - PK-13 portal pack screens

- New `/brands/:brandId/packs` page in the admin portal: pack list, create/edit with slot rules and template pools, and a details dialog with submit, withdraw, review, publish, retire and delete. Review and publish send the version that was read.
- Loop choice: the availability preview counts published templates per slot only. Edition stock is still checked by the API at publish; a live stock check is PK-20.
- Verified: `npx ng test --watch=false` (80 tests) and `npm run build`. Not walked through in a browser (ports 3000/8080 were in use by the main checkout).
- Review fixes: an approved pack can go back to draft, and the preview and form reject a pool holding an unpublished template, as the API does.

## 2026-12-12 - PK-20 pack offerability check

- New `PackOfferabilityService` in `collectb-pack`: a pack is offered only if it is published, inside its sale window, its brand licence is active, no pool template is unpublished, and every slot has enough templates with a free serial. It answers with a reason. No REST endpoint yet (PK-50); the answer is advisory until a hold is created (PK-21).
- Loop choice: kept the existing `PackSlotTemplatePolicy` instead of the `IssuabilityPolicy` port named on the card. Same published rule, in bulk and without throwing inside a transaction.
- Verified: full backend suite, 318 tests (1 skipped), including 10 new in `PackOfferabilityIT`.

## 2026-12-13 - PK-21: checkout hold for primary pack sales

- A buyer can now hold one pack: serials for every card are reserved all or nothing, the price and brand terms are snapshotted, and repeating the idempotency key returns the same order. Commerce owns `purchase_order`; ADC owns `pack`, `pack_slot_item` and the reservation. Internal service, no REST yet.
- Changelogs 008 and 011 edited in place (new tables, `edition_serial.pack_id`): **recreate local databases**.
- Loop-chosen defaults (3 open holds and, after the security review, 10 unpaid holds a day per buyer, default 10 minutes without terms, retire keeps open holds, counter numbers not returned) are recorded in the design doc. The draw is a non-random placeholder until PK-22; do not expose checkout before it.
- Verified: `CheckoutHoldIT` (race for the last pack, replay, expiry, all-or-nothing, retire race) and the full backend suite (334 tests, 1 skipped).

## 2026-12-13 - PK-22: secure, recorded pack draw

- Pack contents are now drawn from a secure random seed, uniform per template, without duplicates; the placeholder draw is gone.
- A new `pack_draw` table keeps the seed, inputs and skipped templates so a draw can be reproduced in a dispute. Nothing exposes it. Changelog 008 edited in place: **recreate local databases**.
- Security review: no prediction, bias or application-level leak. Open before checkout: tamper evidence for the record, database read limits, odds disclosure (design doc).
- Verified: known-answer, fairness and property tests, a record replay IT, and the full backend suite (the S3 LocalStack class rerun on its own after a connection error). The test JVM crashed twice in the JDK 27 C2 compiler; the passing run used `-XX:TieredStopAtLevel=1`.

## 2026-12-13 - Brand rarity lists (PK-24)

- Each brand keeps its own ordered rarity list (`rarity` table, `RARITY:*` permissions, Brand Admin writes); templates pick `rarityId` instead of free text, responses still name it.
- A rarity cannot be renamed once approved or published templates use it, nor deleted while in use. Portal: `/brands/:brandId/rarities` and a picker on the template form. Changelogs 002 and 006 and the dev seed edited in place: **recreate local databases**.

## 2026-12-13 - Packs by collection set and rarity odds (PK-25)

- Owner decision: a pack is one collection set, a card count and slots with rarity odds; templates are no longer picked one by one. Odds are never renormalised: a rarity short of stock makes the pack sold out. Templates are frozen at publish.
- Draw algorithm `hmac-sha256-weighted-v2`; the draw input is stored once by hash (`pack_draw_input`). v1 and the old pool tables are gone (pre-release, no migration). Changelogs 008 and 009 edited in place.
- Verified: full backend suite, portal tests and production build, a draw reference vector computed independently. Not clicked through in a running app.
- Reviews: nothing above minor or low. Fixed: rarity names frozen during review, database error text no longer returned by Catalog, published packs count only still-published cards, reorder waits for the reload, the draw input is stored as the exact hashed text. 348 backend tests (1 skipped), 82 portal tests.

## 2026-12-13 - Brand pages share a header with section tabs (UI-01)

- Owner asked for better navigation than three links: the brand screens are now child routes of one `BrandShell` (breadcrumb, name, status, tabs Catalog / Rarities / Packs / Team access). Addresses are unchanged; the router inherits `brandId` from the parent.
- Verified: portal tests (85) and production build. Not viewed in a browser.

## 2026-12-13 - Light and dark appearance in both portals (UI-02)

- Owner asked for a light and dark view. Both portals follow the operating system until the user picks, then remember it per browser. Admin: `ThemeService` toggles `.p-dark` (PrimeNG follows), colours are CSS variables, AG Grid reads them. Collector: tokens use `light-dark()`; the pack-opening prototype stays dark.
- Verified: 85 admin and 65 collector tests, both production builds; the collector pages viewed in a browser. The signed-in admin screens were not viewed.
- Review fixes: light-mode buttons and messages use darker shades (`core/theme-preset.ts`; dark unchanged), and the production build no longer inlines critical CSS, which had dropped the dark palette from the first paint.

## 2026-12-13 - Tamper-evident pack draw record (PK-23)

- A pack's items and draw record are now sealed at hold time with HMAC-SHA256 under a key outside the database, checked by `SealedPackReader` (the only way PK-31 may read contents); triggers make the three record tables write-once. The owner chose this over an external append-only store.
- Production must supply the key; development generates one in `~/.collectb`. Local databases must be recreated (changelog edited in place). Still open: the frozen template list and odds before a hold, and a non-owner database role in production.
- Review fixes: the seal also covers the order and buyer (a genuine pack cannot be moved onto another order), a draw input must match its own digest, and a key file together with real keys stops startup. Verified: full backend suite, 363 tests, 0 failures, 1 skipped.

## 2026-12-13 - Transactional outbox (E-01)

- New shared module `collectb-outbox`: the `outbox_event` table and an `OutboxWriter` that only works inside the caller's transaction; requests now get a server-made correlation id. A module of its own, so producers (PK-31 first) need no adapter each.
- No producers or publisher yet; E-02 adds delivery and the 30-day purge.
- Verified: full backend suite, 373 tests before the review fixes, 0 failures, 1 skipped; then the outbox and filter tests with them.

## 2026-12-13 - Browse-only packs page (PK-53)

- The owner asked for packs in the collector portal before purchase exists: a public read-only list and a `/packs` page with price, size and odds; no stock, no contents, no buying.
- Public like the catalog (chosen by Claude), cached 30 seconds to bound anonymous load.

## 2026-12-13 - Purchase flow: payment, fill and mint request (PK-31)

- `PurchaseService` authorizes, re-checks, captures, then turns the held pack into the buyer's ADCs and writes the two outbox events; a 30-second job finishes what a crash interrupted. No HTTP yet (PK-50) and nothing consumes the events yet.
- Decided by Claude from the architect's recommendations: capture before fill, a paid pack is filled whatever changes afterwards, a hold with a capture in flight is never released by expiry or cancel, and sets cannot be sold before their release date.
- Sealed ADCs are hidden from the vault through the new write-once `pack_adc` table. Verified by `PurchaseFlowIT` (duplicates, concurrency, crashes, failures, tampering) and the full backend suite; review results are in the PR.

## 2026-12-13 - Sample packs in the development seed

- The owner asked for test packs of different sizes and rarities: eleven packs over the demo sets (1 to 20 cards, several odds, draft/review/approved/coming-soon states) and commercial terms for the seeded brand, in a new dev-only changelog.
- `DevSeedPackIT` checks them against the same content and offerability rules the portal uses.

## 2026-12-13 - Same appearance switch in both portals (UI-03)

- The owner noticed the collector portal used a text button where the admin portal has a sun/moon icon; the collector portal now uses the same round icon button.
- Verified by the component tests, lint, build and a look in both modes in the browser.

## 2026-12-13 - Opening a sealed pack (PK-32)

- A collector can list their sealed packs (no contents, only the card count) and open one; only the current holder can, a repeat returns the same cards, and the draw seal is verified first.
- Chosen by Claude from the design recommendation: a pack opens only once every ADC in it is issued, so nothing can be opened until the mint (PK-34) exists. Both reviews found that a pack refunded at the provider could still be opened; it is now refused. Verified by `PackOpenIT` and the full backend suite; recreate local databases (two new columns on `pack`).

## 2026-12-14 - Transferring a sealed pack (PK-33)

- A collector can give a sealed pack to another eligible collector (`POST /api/v1/collectors/me/packs/{packId}/transfer`, idempotency key required). All its ADCs move in one transaction, the pack stays sealed, and the ledger refuses to move or close a single card of it.
- Ledger first, chain follows (D-05): each move is a write-once `pack_transfer` row, numbered per pack, that stays `PENDING` until PK-34 submits it. Chosen by the loop: the recipient is named by collector id, with no acceptance step.
- Verified by `PackTransferIT` and the full backend suite (430 tests, 0 failures, 1 skipped). Security review found that the recipient was checked before the pack was known to be movable, which let a holder of an opened pack probe another collector id; fixed.

## 2026-12-14 - Refunding a sealed pack (PK-35)

- A platform administrator can refund a sealed pack the buyer still holds (`POST /api/v1/admin/packs/{packId}/refund`, new permission `PACK_SALE:REFUND`, MFA outside the development bypass). The cards are voided first, then the money is returned; recovery finishes it after a crash or a lost report.
- A card never submitted for minting gives its serial back; after submission the serial is retired (new `RETIRED` status) and a minted card is burned, with `pack_void` as the pending burn. `pack_refund` is the audit record. Chosen by the loop: paid but unfillable orders move to PK-36.
- Code and security reviews found nothing above low severity. Verified by `PackRefundIT`, `PackRefundMfaIT` and the full backend suite (444 tests, 0 failures, 1 skipped, run with C2 off after two JDK 27 compiler crashes); recreate local databases (a constraint on `edition_serial` changed in place).

## 2026-12-14 - Payment reconciliation (PK-36)

- A job (every 5 minutes) compares the provider's records with ours and applies what a lost report never said; a payment no sale explains, or one that disagrees, is only reported (`ALERT ...` log lines, no metrics stack yet).
- Money for nothing delivered now goes back by itself: captured after a hold ended, or a paid order that can never be filled (serials freed). A capture learned after the hold ran out, with none ever requested, is not a sale.
- Chosen by the loop: refund rather than re-hold, flag orphans, leave a provider refund of a fulfilled sale to the admin refund. Automatic refunds are recorded write-once in the new `system_refund` table (new changeset).
- After review: a failed integrity check never refunds by itself (a wrong key causes it too), and a delivered sale the provider refunded stays reported. Full backend suite: 453 tests, 0 failures, 1 skipped (C2 off).

## 2026-12-14 - Brand payout ledger (PK-41)

- A filled pack accrues the brand's net in two entries (payable now, a reserve share after the contract's reserve days); a refund adds the negative of both. New `reserve_bps` in brand terms, default the whole net.
- Brand admins read their own ledger (`GET /api/v1/brands/{brandId}/payout-ledger`); a platform admin with `PAYOUT:RUN` and MFA marks what is due as paid (mock provider only, no money moves).
- Chosen by the loop: chargebacks do not reverse (the platform bears them, PK-05), manual runs without a schedule, no currency conversion (a run may name a currency other than the payout one), and per-sale ledger rows dated to the day as an exception to PK-04. Verified by `PayoutLedgerIT` and the full backend suite (C2 off). Recreate local databases.

## 2026-12-14 - Collector pack API (PK-50)

- Collectors can hold, pay, follow and cancel an order (`/api/v1/collectors/me/orders`, `Idempotency-Key` on checkout) and list their opened packs; offers, sealed packs, open and transfer were already there. Buyer always from the token; another collector's order answers like a missing one.
- A per-account limit of 20 checkout/pay requests a minute (in process only; PK-62 owns the rest), and in development the mock provider's events are now delivered every second. Opening cannot be tried in the running app until the mint exists (PK-34).
- Chosen by the loop: cancel endpoint added, no dev-only fake mint, the limit of 20. Verified by `CollectorPurchaseApiIT`, `MockPaymentDeliveryIT` and the full backend suite (C2 off).

## 2026-12-14 - Collector portal: buy and open packs (PK-51)

- `/packs` has a Buy button (signed out it leads to sign-in), `/checkout?order=` shows the hold countdown with Pay and Cancel and follows the order, and the new `/my-packs` (in the navigation) lists sealed and opened packs and reveals the cards.
- Opening works only for issued cards, so it cannot be done in the running app before PK-34. No transfer screen (not on the card). Verified by the portal's tests, lint and build; not tried in a browser.

## 2026-12-14 - Pack purchase invariant tests (PK-52)

- Added `PackInvariantIT`: a sealed pack's cards appear in no buyer, recipient, ledger, public or refund response; no pack repeats a template; an expired hold creates nothing and asks for no mint. The design document now maps each epic rule to its test.
- Mint batch, failure and retry cannot be tested until PK-34 builds them.

## 2026-12-15 - Collector birth date, country and state (R-17)
- The collector profile gets `birth_date`, `age_confirmed_at`, `country` and `region` (003-collector edited in place; recreate local databases). `PUT /api/v1/collectors/me/profile` sets them for the caller only: the birth date once (a different one is 409), the place while the account is ACTIVE. Admin reads omit the birth date. Self-declared, not verified. The loop chose this design for PK-63.
- The collector portal profile page has a form for them.
- Verified: CollectorDetailsIT, portal tests, lint and build.
## 2026-12-15 - Purchase limits and a screening hook (PK-62)
- Pack definitions get an optional `max_per_collector` (platform default 10 via `collectb.commerce.purchase.max-per-collector`); checkout counts the buyer's bought or being-bought orders for the pack under the per-buyer lock, so concurrent checkouts cannot exceed it (409). The admin pack form and details show and send it. Local databases need recreating (009 changed in place).
- `PaymentScreeningPort` (optional bean) lets a provider's fraud result refuse a payment after authorization; refusal voids the authorization and fails the order. Rate limiting (429) already came with PK-50. The loop took the card's suggestion as the decision.
- Verified: CollectorPurchaseApiIT (limit, release, default, three parallel checkouts, screening refusal), PackApiIT round trip, admin portal 88 tests and build.

## 2026-12-15 - Age confirmation and country/state block list at checkout (PK-63)
- Checkout (and the recheck before payment) now refuses a collector with no confirmed birth date, under the minimum age (default 18), with no country, or in a blocked country or US state; no hold is made and the refusal is recorded in `checkout_refusal`. The block list (`purchase_block_rule`, empty by default; counsel decides what goes in) is read and edited only by platform admins (`PURCHASE_RESTRICTION:MANAGE`, edits need MFA step-up) through `/api/v1/admin/purchase-restrictions`; removed rules stay on record.
- Location is the declared profile place (self-declared). Test collectors and the dev seed user now carry a birth date and place. The portal shows the reason and links to the profile.
- Verified: new tests in CollectorPurchaseApiIT (unconfirmed, minor and exactly 18, blocked state and country with no hold, blocked after the hold, admin-only edits), portal tests, lint and build.

## 2026-12-15 - In-process outbox publisher with idempotent consumers (E-02)
- `OutboxPublisher` (collectb-outbox) delivers due, unpublished outbox rows to the `OutboxConsumer` beans that list their type and version. One event per transaction, claimed with `FOR UPDATE SKIP LOCKED`; a receipt row (`outbox_receipt`, consumer plus event id) is written in the same transaction as the consumer's work, so a repeated delivery has no second effect and a failing consumer rolls back every consumer's changes for that event. Timer in `OutboxPublisherJob` (`collectb.outbox.publisher.*`, can be switched off).
- On failure the row stays unpublished: attempts go up, `next_attempt_at` moves out by a doubling delay (5 s to 15 min), `last_error` keeps only the consumer name and exception class. After 10 attempts the row is parked (`dead_at`, error log). Unknown types and versions are left untouched. Published rows and receipts are purged after 30 days. The loop chose these numbers; D-07 gave none. Changeset 013-02 is appended, so no database recreate is needed.
- Verified: OutboxPublisherIT (11 tests: delivery, repeated delivery with no second effect, rollback on failure, retry, parking, unknown type, backoff, purge, failure outside a consumer, log without messages, consumer name check) plus the existing outbox tests. No consumer exists yet, so nothing is delivered in the running app.

## 2026-12-15 - Custody module and CustodyPort (K-01)
- New module `collectb-custody` (plain Java, no sibling or provider dependency) with `CustodyPort` (resolve-or-create wallet by collector and idempotency key, find, and the freeze and recovery hooks suspend, reinstate, beginRecovery, completeRecovery), `CustodyWallet` (wallet id, collector id, status), `WalletStatus` with its transition table and the custody exceptions. Wired into the parent pom and platform-api.
- The loop chose the transition table (extends the lifecycle chain in the design: SUSPENDED back to ACTIVE, recovery that fails back to SUSPENDED, CREATED to SUSPENDED so a freeze cannot be bypassed, CLOSED from any non-final state) and that a new wallet may be CREATED until the provider confirms, so callers treat only ACTIVE as usable.
- Verified: CustodyPortContractTest (5 tests: no provider type reachable from the port, with a self-test that the detector sees a key type; exact shape of every changing call ending in the idempotency key; wallet fields; lifecycle table). Code review fixes: closure-based leak check, CREATED to SUSPENDED, closeWallet, resolve semantics documented. Tables, adapter and service are K-02 to K-04.

## 2026-12-15 - Custody schema (K-02)
- New changelog `015-custody.xml` (registered after the outbox): `custody_account` (one per collector, provider name, provider account reference) and `custodial_wallet` (provider wallet reference, public address, status, version), with real foreign keys to `collector`. No column can carry key material; the address check accepts only the 20-byte public form, so a 32-byte private key is refused.
- Loop-chosen rules: one custody account per collector; at most one wallet per account that is not CLOSED (a partial unique index, so a closed wallet is replaced by a new one); a wallet beyond CREATED must have its provider reference and address; address (case-insensitive) and provider reference are unique. Status check matches `WalletStatus`.
- Verified with `CustodySchemaIT` (8 tests, empty Testcontainers database) plus the K-01 contract test. Appended changeset, no database reset needed. No entity or repository yet (K-03/K-04). Not run against the live app.

## 2026-12-15 - Sandbox custody provider (K-03)
- New `CustodyProvider` interface (the custody context's side of a provider: `createWallet`, `findWallet`, `changeStatus`, each with a request key) and `ProviderWallet`, in `collectb-custody/.../provider`; `CustodyPort` is unchanged and reaches no provider type. `SandboxCustodyProvider` is a deterministic in-memory fake: reference and address come from a hash of the request key, a wallet reads CREATED until a configurable delay passes and then ACTIVE, and status changes follow `WalletStatus` and are idempotent by key.
- `SandboxScenario` injects slowness (`latency`), N transient failures (`CustodyUnavailableException`), definitive refusal, and the confirmation delay; properties `collectb.custody.sandbox.*`. `SandboxCustodyConfiguration` creates the beans only when `collectb.custody.provider=sandbox` (set in the development profile); `SandboxCustodyProviderGuard` stops startup unless the profile is development or test, and always under prod/production (same pattern as the mock payment guard).
- Verified with `SandboxCustodyProviderTest` (12) and `SandboxCustodyProviderGuardTest` (2), plus K-01 and K-02 tests. Nothing consumes the provider yet (K-04). Not run against the live app.
- Reviews (code and security): nothing above low. Fixed: profile names are matched case-insensitively. Left as known LOW: a deploy that sets no profile falls back to `spring.profiles.default=development` and would pass the guard (same as the existing dev seed and mock payment guards); the sandbox key maps grow without bound (dev only).

## 2026-12-15 - Idempotent wallet service (K-04)
- `CustodyService` (in `collectb-custody`, plain JDBC on its own tables, `spring-boot-starter-jdbc` added) implements `CustodyPort`. Each call stores its intent in a short transaction before the provider is called (the wallet in CREATED, or a `custody_request` row), calls the provider with no transaction open (keyed by the wallet id, or the caller's key), then records the answer in a second short transaction. Concurrent first calls for one collector are serialised by the row lock on the collector's `custody_account`, so exactly one wallet is created; the partial unique index backs it.
- New appended changeset `015-02-custody-request` (no database reset): one row per idempotency key with operation, collector, wallet, target status and outcome PENDING/DONE/REFUSED. Same key with another collector, operation or target is a `CustodyException`; a PENDING row is driven to its end by the same key after a provider timeout; a definitive provider refusal is stored as REFUSED and replayed. Each operation has its own allowed start states (suspend from CREATED/ACTIVE/RECOVERY_PENDING, reinstate and begin recovery from SUSPENDED, complete recovery from RECOVERY_PENDING, close from any non-final).
- The `CustodyPort` bean is created in `SandboxCustodyConfiguration`, so it exists only with the sandbox provider; production has no bean until a real provider is added. A lock-order deadlock (account vs wallet) found by the concurrency test is fixed (account locked first everywhere). Verified with `CustodyServiceIT` (12 tests, 16 concurrent callers) plus K-01 to K-03 tests. Nothing calls the service yet (K-05, issuance). Not run against the live app.
- Reviews (code and security): no blocker. Fixed: one change at a time per wallet (a second key gets a retryable `CustodyUnavailableException` while another key is still PENDING), a wallet that moved on during a change ends the request as REFUSED instead of leaving it PENDING, a provider refusal while confirming during a change is recorded as REFUSED, provider messages are replaced by a fixed one before they cross the port, `CustodyPort` Javadoc now states the trust model (callers derive idempotency keys on the server, check collector eligibility first, and authorize wallet ownership themselves). Tests grew to 14. Left as known: the idempotency key is one global namespace (fine while keys are server-derived); a RESOLVE request is stored DONE before the provider confirms (a repeated call still drives confirmation); the module now depends on `spring-boot-starter-jdbc` (CLAUDE.md row updated).

## 2026-12-15 - Blockchain module and BlockchainPort (B-01)
- New Maven module `collectb-blockchain` (plain Java, no sibling or chain-library dependency) with `BlockchainPort` (`submitMint`, `submitMintBatch`, `findMint`, `findMintBatch`, `observedEvents`), public value types (`WalletAddress`, `ProofHash`, `TransactionHash`, `TokenRef`), mint and batch views, `MintState` lifecycle, `MintFailure` catalogue and `BlockchainException`, `BlockchainUnavailableException`, `IdempotencyConflictException`. Registered in the root and Platform API poms; CLAUDE.md module table updated.
- Decisions taken by the loop after a code review that found port gaps (all fixed before commit): one idempotency namespace and one live mint per ADC; a batch has a key, a lookup and a `settled`/`allConfirmed` rule so a pack is failed only when no token can still appear; views carry transaction, token, block, log index, confirmations and the required N so they match observed events; events have their own state type and a delivery-order cursor; the caller owns ordering and the chain side signs. Recorded in the design doc ("Blockchain port (B-01, built)").
- Verified with `BlockchainPortContractTest` (9) and `CustodyPortContractTest` (5), which now share `PortLeakDetector`. No tables, adapter or caller yet (B-02 to B-05). Not run against the live app.

## 2026-12-15 - Blockchain schema (B-02)
- Appended changeset `016-blockchain.xml`: `blockchain_mint_request`, `blockchain_token`, `blockchain_event` (unique on tx hash + log index), `blockchain_cursor`. No local database reset is needed. Design doc paragraph "Blockchain schema (B-02, built)" lists what the schema enforces and what the B-04/B-05 services must keep.
- A code review of the first draft found gaps, fixed before commit: one key namespace across single and batch mints with a content fingerprint, the mint recipient kept apart from the owner mirror, a mismatch flag and event dispositions for reconciliation, a cursor table, CONFIRMING bounds and an attempt number for "latest attempt". My own first draft also had a CHECK that passed on NULL (a chain without its contract); fixed and tested.
- Verified with `BlockchainSchemaIT` (18 tests, Testcontainers). Not run against the live app; no service uses the tables yet (B-03 to B-05).

## 2026-12-15 - Sandbox chain adapter (B-03)
- `ChainProvider` seam and `SandboxChainProvider` in `collectb-blockchain`: numbered blocks, confirmation after N blocks (configurable, default 3), manual mining for deterministic tests or a block time that follows the clock; scenario switches for latency, unavailability (also after the chain accepted the call), refusal, on-chain failure, stalled and expired transactions, reorganisation, event redelivery and reversal. Platform API gets `SandboxChainConfiguration` and `SandboxChainProviderGuard` (development/test profiles only, never prod/production); the development profile turns it on with a 2-second block.
- Decisions taken by the loop after a code review: `MintState` now allows REVERTED to SUBMITTED, CONFIRMING or CONFIRMED; a CONFIRMED mint stays CONFIRMED in `findMint` while the event stream reports a later revert; an on-chain failure is final; cursors carry the run and a foreign cursor restarts the stream; token numbers start at the start time in the development configuration. Recorded in the design doc ("Sandbox chain (B-03, built)").
- Verified with `SandboxChainProviderTest` (25), `SandboxChainProviderGuardTest` (3), `BlockchainPortContractTest` (9) and `CustodySchemaIT` (8, proving the context still starts with the sandbox chain on); one `CustodySchemaIT` run failed once on context startup and passed on rerun (a Testcontainers hiccup, not reproduced). No service uses the chain yet (B-04). Not run against the live app.

## 2026-12-15 - Submit mint with persisted intent (B-04)
- `BlockchainService` implements `BlockchainPort` over the B-02 tables and the B-03 `ChainProvider`: intent and fingerprint stored before the chain is called, answer recorded after, idempotent by key, ambiguous outcomes stay pending (SUBMITTED) and are refreshed from the chain on read. Bean in `SandboxChainConfiguration` (sandbox chain only); `collectb-blockchain` now depends on `spring-boot-starter-jdbc`. New `MintInFlightException`; `BlockchainPort` Javadoc gained the trust and "not inside a transaction" notes.
- Decisions taken by the loop after a code review (all fixed before commit): key lookup before the live-mint rule; a definitive chain refusal is stored FAILED/REJECTED; unexpected provider errors are "unavailable"; forbidden or mismatched chain answers are flagged (`ILLEGAL_MOVE`) or rejected, never applied; bounded retry on unique-index races; the service refuses to run inside a transaction. Recorded in the design doc ("Mint service (B-04, built)") with the rule B-05 uses for SUBMITTED rows.
- Verified with `BlockchainServiceIT` (19 tests, Testcontainers, incl. crash-after-submit: the intent and the chain's transaction survive a lost answer, a later read or a retry with the same key completes it, one token), `SandboxChainProviderGuardTest` (3), `BlockchainPortContractTest` (9). Nothing calls the service yet; not run against the live app.

## 2026-12-15 - Blockchain reconciliation job (B-05)
- `BlockchainReconciler` (plain JDBC, `collectb-blockchain`) refreshes open mints from the chain, resubmits SUBMITTED mints the chain never saw (same key), stores the chain's events once by (tx hash, log index) with a cursor that moves in the same transaction, matches them to records by token and flags what does not fit (`mismatch_code`, event disposition MISMATCH) without changing it. `BlockchainReconciliationJob` in platform-api runs it every 30 s (sandbox only). `BlockchainService.apply` now ignores a stale answer behind the record and flags a changed token reference.
- Decisions taken by the loop after a code review (design doc, "Reconciliation (B-05, built)"): mismatch rules and codes, position compared only when both sides are final, events before their record are matched later and not ignored, poison events skipped, flags kept until a person clears them (no tool yet).
- Verified with `BlockchainReconciliationIT` (15: confirm and match, replay/redeliver/reorder keep one row each, lost answer, resubmit after the wait, on-chain failure, confirmed-then-reverted flagged and unchanged, wrong wallet, duplicate mint, transfer/burn, reorg block move not a mismatch, stale answer not a mismatch, concurrent runs), `BlockchainServiceIT` 19, `BlockchainSchemaIT` 18, guard test 3, contract test 9. Not run against the live app.

## 2026-12-15 - Mint batch per pack (PK-34, first slice)
- A filled pack is minted as one batch and its cards become ISSUED, so a bought pack opens: `PackMintService` (adc; `pack_mint`, `pack_mint_item`, salt and issuance hash in `registry_entry`, settle idempotently per card), `PackMintRequestedConsumer`, `PackMintOrchestrator` and `PackMintJob` (platform-api; custody wallet + `BlockchainPort.submitMintBatch`, settle from `findMintBatch`), `CustodyPort.findActiveWalletAddress`. Changeset 017 is appended (no database reset needed). On in the development profile (`collectb.pack-mint.enabled`), off in the ITs that fill packs.
- Decisions taken by the loop after an architect design and a code review (design doc, "Pack mint (PK-34, built, first slice)"): tokens go to the original buyer's wallet; random per-card salt; retry only failed cards under a new key (max 3); late or replaced attempts change nothing; a key conflict or mint in flight never fails cards. Open: transfers in order, burns for refunds, reveal, a STUCK state with an operator path.
- Verified with 8 new tests in `PackOpenIT` (17 total: one batch then open, repeat request, crash after submit, failed batch retried without duplicate tokens, partial answers, late answer, void and cancelled pending), plus `PackRefundIT`, `PackTransferIT`, `PurchaseFlowIT`, `RegistryEntryIT`, custody and blockchain suites. Not run against the live app; the full backend suite ran only in CI.

## 2026-12-16 - Stuck pack mints: alert, retry, release for refund (PK-34d)
- A pack mint that has not moved for an hour, or whose last attempt failed, is flagged and logged as `pack_mint_stuck`. A platform admin (`PACK_MINT:OPERATE`, MFA) can retry it or release it so the pack can be refunded; both are audited in `pack_mint_operator_action`. Changeset 018 is appended, no database reset needed.
- A release is safe only behind `BlockchainPort.fenceMintKey`: the key is taken out of use, and refused if it was ever registered or a card has a live mint under another key. Code and security review found the other-key hole and an unaudited crash path in the first draft; both fixed with regression tests. Also fixes PK-34 treating a mint in flight as a failed mint.
- Verified with 11 new tests (`PackRefundIT` 26, `PackRefundMfaIT` 3) plus `PackOpenIT`, `PackTransferIT`, `RegistryEntryIT` and the blockchain suites. Not run against the live app; there is no admin screen yet.

## 2026-12-17 - A refused re-send of a mint no longer marks the mint failed (B-04b)
- If a mint reached the chain but its answer was lost, a refusal of the re-send used to record the mint FAILED, so the pack could be refunded and still get its token. Sends are now counted per key (`send_count`, changeset 019 appended), and a refusal is final only for the only send; this covers the reconciler's re-send too.
- Fails closed: a mint whose re-sends are refused for good stays stuck until a person looks at it. The operator action for that and the requirements on a real chain adapter are card B-04c.
- Verified with 5 new tests in `BlockchainServiceIT` (the first four failed before the fix) plus the blockchain and pack suites; code and security review findings applied or carded.

## 2026-12-17 - No wallet or mint for a suspended or closed buyer (PK-34e)
- The pack mint checks the buyer's eligibility before it creates a custody wallet or sends the batch, and reconciliation checks it again before re-sending a stored batch (`MintResendPolicy`). The pack waits, and can be refunded or released for refund unless its batch is already stored.
- The re-send path was found by the security and code reviews; it has a regression test.
- Verified with 6 new tests in `PackRefundIT` plus the pack, blockchain and custody suites. Whether a sealed pack may be transferred while its mint is in flight is left as an open product question.

## 2026-12-17 - No sealed-pack transfer before the mint is confirmed (PK-34f)
- Owner decision: a sealed pack can be transferred only once every card in it is ISSUED. Otherwise the buyer and the holder could differ while the mint is stuck, the buyer is suspended or a refund is due.
- `PackTransferService` refuses with 409 "This pack is still being confirmed" under the pack lock, before the recipient is checked. The collector portal has no transfer action yet.
- Verified with 2 new tests in `PackTransferIT` (both failed before the change) plus the pack, vault and purchase suites.

## 2026-12-17 - Neutral hosted login page

- Removed the hardcoded "Collectb Admin Portal" footer (and its `.footer` CSS) from the Thymeleaf `login.html`: the page is the shared sign-in for collectors, brand users and admins, so it must not name one portal.
- No per-audience footer: admins and brand users share a client, so they cannot be told apart before login; the card header already says "Collectb".
- Verified with `CollectorSessionRenewalIT`, `Oauth2PkceAuthorizationCodeFlowIT`, `CollectorOauth2ClientIT` (9 tests, green) and by viewing the template in a browser.

## 2026-12-17 - Sealed-pack transfers go to the chain in order (PK-34b)

- After a sealed pack changes hands, a job sends its tokens to the new holder's custody wallet: one transaction per ledger transfer, strictly in sequence order, retried under a new key only after a recorded failure.
- The blockchain module stores each request before sending it and remembers every transaction hash it was seen in, so reconciliation can tell a reorg of our own transfer from a transfer we never asked for (both reviews found the first version got this wrong).
- Open, on the board: a suspended or closed intermediate recipient blocks the chain transfers to every later holder of the pack (settled next entry, PK-34g).
- Verified with `PackTransferChainIT` on the sandbox chain and the full backend suite. Changeset 020 is appended, no local database reset needed.

## 2026-12-18 - Dev-only implementation status page
- Added `/dev/status` to the collector web portal: a table of what is built for the vault, the wallet, the collector web portal screens, the admin portal screens and the (not started) mobile app. Each cell is worked out from the source of the checkout on every request (controller mappings, API calls in the portals, provider classes), so it follows the code without upkeep. A new feature needs a row in `src/lib/devStatus.ts`.
- Development only: the page returns 404 unless `NODE_ENV` is `development`, is not linked from the navigation and is marked noindex. It reads the local repository, which a production build never has.
- Verified with `devStatus.test.ts` (detection, sandbox versus real provider, specs ignored, mobile project), `npm test`, `npm run lint`, `npm run build`, a look at the page in development and a 404 from a production build. Board card: dev-only status page.

## 2026-12-17 - A pack is passed on only after its last transfer is confirmed (PK-34g)

- Owner decision: a sealed pack cannot be given on until its previous chain transfer is CONFIRMED (409 "still moving to you"). This removes the case where a suspended or closed middle holder blocks the chain transfers of everyone after them.
- A failed or stuck transfer now also blocks re-gifting, so the holder waits for the retry; the orchestrator's head-of-pack rule stays as a second guard.
- Verified with the pack ITs (`PackTransferIT`, `PackTransferChainIT`, `PackRefundIT`, the rest of `Pack*IT`); the chain tests now confirm each transfer before the next is made.


## 2026-12-17 - MFA factor and step-up rules decided (D-09)

- Recommended option taken at the owner's instruction: passkeys primary, authenticator app (TOTP) as the supported fallback, email OTP only in an admin-approved recovery flow, no SMS. TOTP is built first (M-01, M-02) and passkeys follow as their own card.
- A step-up is valid for 10 minutes, configurable, counted from when the second factor was verified. The list of operations that require it is in the design doc; each is switched on by its own card.
- Docs only, no code change.

## 2026-12-17 - Authenticator app enrollment and verification (M-01)

- A user can enroll a TOTP authenticator: secret sealed with AES-256-GCM (key from configuration, startup guard in production), 10 hashed single-use recovery codes, each code accepted once, five wrong codes lock the factor for 15 minutes.
- Self-service endpoints under `/api/v1/me/mfa`; disabling and replacing recovery codes need a token issued after a second factor, which M-02 issues. Changeset 001 edited in place (pre-release).
- Verified with `TotpGeneratorTest` (RFC 6238 vectors, cipher, key guard) and `MfaEnrollmentIT` (12 cases incl. concurrent same code, lockout, no secret in database, response log or status).

## 2026-12-17 - Step-up challenge issues an MFA-strength token (M-02)

- `acr_values=mfa` on the authorization request sends the user to a `/mfa` page; a correct authenticator or recovery code returns to the request and the token carries `auth_strength=mfa_pwd`, `amr=[pwd,otp]` and `mfa_at`, with `exp` clamped to the step-up window (`collectb.security.step-up-window`, default 10 minutes). `mfa_at` is never renewed by a later request.
- Catalog approve/publish/retire (and the other callers of `CatalogStepUpAuthorizationService`) now need a fresh `mfa_at`, not only the strength claim; fixtures in the catalog and pack tests mint it. The development bypass is untouched.
- Verified with `StepUpFlowIT` (no acr is pwd; acr is mfa through the page; wrong code stays; `prompt=none` is a 400; silent renewal keeps the original time), `CatalogStepUpAuthorizationServiceTest` (window, missing and future `mfa_at`) and the existing Catalog/Pack MFA ITs.
- Security review (subagent): no path to an mfa token without a verified factor. Its medium finding (strength was a property of the browser session, so any client in the window got it) is fixed: the claims are issued only when the authorization request carried `acr_values=mfa`; the window is validated at startup (above zero, at most 15 minutes) and never lengthens a token. Not built, left for cards: lockout escalation and a per-session throttle on `/mfa`, audit events and notification for lock and recovery-code use, ending the remaining window when the factor is disabled.

## 2026-12-18 - Stop PackPersistenceIT from wiping the development sample packs
- `PackPersistenceIT` deleted every row of `pack_definition` after each test, including the development seed's sample packs, so `DevSeedPackIT` failed whenever it ran after it. CI's file order hit this from PK-34b on (Backend check red on `release`, PRs 92, 97 and 98); local runs happened to use the other order.
- The test now removes only the packs it made. Verified by running both with `-Dsurefire.runOrder=reversealphabetical`. Not a board task (test hygiene).

## 2026-12-18 - Portal step-up prompt (M-03)
- Where review, publish and retire are hidden for want of a recent second factor (catalog and packs), the admin portal now shows a "Confirm with authenticator" button. It restarts the sign-in with `acr_values=mfa`, the user enters the authenticator code on `/mfa`, and the portal returns to the page it was on (return path kept in session storage, only a path of this app is accepted).
- `GET /api/v1/me` gained `stepUpValidUntil` (`mfa_at` plus `collectb.security.step-up-window`), so the portal counts the second factor only inside its window and shows the prompt again when it lapses, instead of trusting the strength claim alone.
- Needs M-02 (PR 98) for the sign-in side; until it is in `release` the button leads to a normal sign-in. Verified with Vitest (window logic, button, return path) and `BrandPortalControllerIT`; admin build passes. Not tried in a browser against a running stack.

## 2026-12-18 - Step-up hardening (M-07)
- Lock time doubles per further lock (15 min up to 24 h), `POST /mfa` is throttled per user and address, locks and recovery-code use become outbox events (no consumer yet), tokens carry `acr`, and disabling the factor stops later renewals being stepped up. New column `identity_credential.lock_count` (changeset edited in place: recreate local databases).
- Not done: controlled first enrollment for privileged accounts, which needs a decision.

## 2026-12-18 - Issuance authority (A-07)
- Seeded `BRAND_ISSUER` and `ADC:ISSUE/READ/CANCEL`, refused self-granting it, and added `IssuanceAuthorityPolicy` (permission, role on the brand, second factor, ACTIVE brand to issue) with its adapter. Nothing calls it until A-12.
- A suspended brand can still cancel. The issuer role has no catalog read permission; give `BRAND_VIEWER` as well where browsing is needed.
- Security review found no bypass. Two low residuals: a second account can be granted the role, and a revoked grant lasts until the token expires.

## 2026-12-18 - Main design doc brought up to date and kept that way (DOC-06)
- Added pack sales, the decisions D-01 to D-09 and PK, the modules as built and the issuer and step-up rules to `platform-design-and-tech-stack.md`; it had not moved since 2026-12-08.
- CLAUDE.md workflow step 5 now requires updating it in the same commit when a change alters what it describes, and the code-reviewer agent reports a missed update. The Word copy is not maintained.

## 2026-12-18 - Forward /mfa through the portal dev proxies (M-03)
- Trying the step-up in a browser showed the redirect to `/mfa` was served by the admin portal router ("Cannot match any routes") because only `/api /oauth2 /login /logout /.well-known` were proxied. Added `/mfa` to `collectb-admin-portal/proxy.conf.json` and the collector portal rewrites in `next.config.ts`; CLAUDE.md and the collector README list it.
- Verified in the browser against a reset local database with the catalog MFA bypass off: reviewer enrolled an authenticator, "Confirm with authenticator" led to the code page, the portal returned to the catalog with the prompt gone, the token carried `auth_strength=mfa_pwd`, `amr=[pwd,otp]` and a 10-minute lifetime, and retiring a published template then returned 200. The sample template CHARIZARD-004 is now retired in that local database.

## 2026-12-18 - Step-up for platform administration (M-04)
- Account, role-assignment, role/permission and brand licence-status changes now need a fresh second factor (`adminStepUpPolicy`, same rule and development bypass as Catalog). Every role assignment counts, including a Brand Admin's own team changes.
- The portal shows the step-up prompt on the users, team access, admin brand, roles, permissions and role-permissions pages.
- Verified: new `AdminStepUpIT` (each operation refused without a fresh factor, accepted with it), full backend suite (the only failures were four catalog IT fixtures, updated with a stepped-up admin token and rerun green), portal tests and build. Security review found no bypass; first-time enrollment with only a password is noted on M-07.

## 2026-12-18 - Decision D-06: who may issue ADCs
- Owner decided: brand-scoped `BRAND_ISSUER` with `ADC:ISSUE`, `ADC:READ`, `ADC:CANCEL`; `BRAND_ADMIN` reads and cancels only; step-up for issue, cancel and retry; no second approver and no platform operator for now; nobody may grant `BRAND_ISSUER` to themselves.
- Documentation only; the role and keys are seeded by A-07.

## 2026-12-18 - Step-up hardening (M-07)
- Lock time doubles per further lock (15 min up to 24 h), `POST /mfa` is throttled per user and address, locks and recovery-code use become outbox events (no consumer yet), tokens carry `acr`, and disabling the factor stops later renewals being stepped up. New column `identity_credential.lock_count` (changeset edited in place: recreate local databases).
- Not done: controlled first enrollment for privileged accounts, which needs a decision.

## 2026-12-18 - Help section in the admin portal (DOC-01)
- Added `/help` with short task guides for brands. A guide is a Markdown file in `collectb-admin-portal/public/guides/` plus an entry in `features/help/guides.ts`; brand guides show to brand users, platform guides only to platform admins.
- The guides are public static files, so the role filter is for relevance, not secrecy. A small renderer covers headings, lists, bold, code and links instead of adding a Markdown dependency; raw HTML shows as text.
- Verified with `npx ng test --watch=false` and `npm run build`. Not yet viewed in the running portal. The first real guides are DOC-02.


## 2026-12-18 - Issuance authority (A-07)
- Seeded `BRAND_ISSUER` and `ADC:ISSUE/READ/CANCEL`, refused self-granting it, and added `IssuanceAuthorityPolicy` (permission, role on the brand, second factor, ACTIVE brand to issue) with its adapter. Nothing calls it until A-12.
- A suspended brand can still cancel. The issuer role has no catalog read permission; give `BRAND_VIEWER` as well where browsing is needed.
- Security review found no bypass. Two low residuals: a second account can be granted the role, and a revoked grant lasts until the token expires.

## 2026-12-18 - Breadcrumbs and pack list paging in the collector portal
- Added a `Breadcrumbs` component to packs on sale, checkout and the opened-pack view. A signed-in collector sees the trail start at My packs, a visitor at Home.
- The packs list had no paging; it now shows 9 per page with `?page=` in the address, a "Page x of y" line, and carries the page to checkout and back. Paging is in the browser because the API sends every pack on sale (at most 50).
- Verified with `npm test`, `npm run lint`, `npm run build`, and in a browser with faked packs and session.

## 2026-12-18 - First brand guides (DOC-02)
- Added two Help guides for brands: create a collection, and get a template approved, including the order they depend on (collection approved before its templates, published last).
- Followed in the running portal with two Brand Admins. The authenticator check was not exercised (development bypass).
- Seen on the way: the review queue offers Review on a template whose collection is not yet approved, and the server then refuses.

## 2026-12-18 - UI/UX review agent
- Added `.claude/agents/ux.md`: reviews screens at phone and desktop widths and suggests improvements ranked by impact; it never edits.
- `CLAUDE.md` workflow step 4 now runs it after any screen change. Not yet run on a screen.

## 2026-12-18 - Collector portal sitemap: public side and Profile
- The owner found it unclear which pages were their own. Every page now has one menu: Packs on sale, Collections, Profile (Sign in for a visitor).
- Everything personal sits under Profile: `/profile` (My collection), `/profile/packs`, `/profile/account`. `/home` and `/my-packs` are gone (pre-release, no redirects). Notifications join as a fourth section when built.
- Added public `/collections` and `/collections/{id}` over the existing public catalog API; no backend change.
- Verified with `npm test`, `npm run lint`, `npm run build` and in a browser (signed-in screens with a faked session).

## 2026-12-18 - Buying and brand-account fixes from the UX review
- A signed-out Buy now offers sign in or create an account and returns to the same page of the pack list; only a page number is remembered, never an address.
- The birth date and country requirement is named on the packs page; the refusal says "Account", links there, and Account links back after saving. When to collect them is still an open owner question.
- A brand-only account gets `/brand-account` with a link to the brand portal instead of a silent redirect. Single-card packs read "1 card".

## 2026-12-19 - Medium UX review findings in the collector portal
- Checkout shows brand, collection, card count and odds, and the Pay button names the price. Items and packs being confirmed refresh every 5 seconds.
- Packs link to their collection and a collection lists its packs on sale; the public packs response gained `collectionId`. A finished reveal and an empty collection offer a next step.
- Sign-up, sign-in and portal choice have the shared menu. Account shows the details form under one status line in place of five status fields.

## 2026-12-19 - Users page: roles are granted only from the user's details
- Removed the "Grant access" card from the admin portal's Users page; the details dialog's "Add role" already does it. Also removed a stray unclosed `cb-card` wrapper around the grid.
- A Brand Admin adds someone who is not yet in their list from the brand's Team access tab, which keeps its grant form.
- Verified with the portal tests (104 passed) and the production build. Not looked at in a running app.

## 2026-12-19 - Collector accounts stay out of the brand portal (SEC-01)
- A collector signed in to the collector portal got into the brand portal by single sign-on: the shared sign-in cookie, not a shared token. The authorization server now refuses client `collectb-web` to an account with no non-collector role, at `/oauth2/authorize` (matched on the decoded path; to `/login?notAllowed`) and at `/oauth2/token`.
- The portal APIs already required brand or platform permissions, so no brand data was exposed through them.


## 2026-12-19 - My Brands: one row per brand
- A brand on which the user holds several roles appeared once per role. The admin portal now groups them into one row with a "My roles" list; the API is unchanged.
- Verified with the portal tests (105 passed, one new for the grouping) and the production build. Not looked at in a running app.

## 2026-12-19 - Team access: roles are granted and revoked from the user table
- Replaced the "Grant access" card and the per-role revoke buttons on a brand's Team access tab. "Add access" above the table adds someone new; "Edit roles" on a row adds or revokes that user's roles in a dialog, and a revoke now asks to be confirmed.
- The platform admin's brand page still has the old card and buttons.
- Verified with the portal tests (111 passed) and the production build; code and UX reviews from the source. Not looked at in a running app.

## 2026-12-19 - Users tab is for platform admins only
- The Users tab duplicated each brand's Team access tab for brand users. It is now shown to platform admins only; anyone else who opens its address lands on My Brands.
- Portal visibility only: the API and its brand scoping are unchanged. Team access does not show effective permissions, which the Users details dialog did.
- Verified with the portal tests (two new) and the production build. Not looked at in a running app.

## 2026-12-19 - The portal no longer offers Brand Issuer on your own account
- The server refuses a self-grant of BRAND_ISSUER (D-06), and the portal showed only "Failed to grant access". Team access and the Users details dialog now leave the role out on your own account and say why.
- The server rule is unchanged. The platform admin's brand page takes a typed email and still shows the generic message.
- Verified with the portal tests (114 passed) and the production build. Not looked at in a running app.

## 2026-12-19 - Guides stay in step with the portals (DOC-03)
- The definition of done now says a change to a user-facing flow updates its guide and on-screen help in the same pull request, and a new UI card names the guide it touches.
- The code reviewer's checklist checks it. Documentation and agent instructions only; no code, so no tests run.

## 2026-12-20 - Tokens of a refunded pack are burned (PK-34c)
- A refund voided the cards but left their tokens live. A job now burns all of a pack's tokens in one transaction, retries until the chain confirms (new key only after FAILED), and logs `pack_burn_stuck` once after an hour. The refund itself does not wait.
- Reconciliation now recognises the platform's own burns; a flagged token of a refunded pack is burned too. No operator retry screen.
- New changeset 021 instead of editing 008/016, as PK-34b did, so local databases need no reset.
- Verified with the backend suite, including the new `PackBurnIT` on the sandbox chain. No real chain adapter or contract burn role yet (B-06).

## 2026-12-20 - Card metadata is generated by the platform (CAT-09 decisions)
- The owner decided: ERC-721 style file, one per card at issuance with its serial, always platform-generated (no brand URI), public once revealed and unreachable while sealed; hash as in D-04.
- Recorded in both design documents and on the card. Documentation only; nothing is built, and the template still asks for a metadata URI.

## 2026-12-20 - Contract interface and anchor spec drafted (B-06)
- Proposed two contracts (cards, checkpoints) in `docs/design/contracts/ICollectb.sol` with `blockchain-contract-spec.md`: all-or-nothing batches of at most 100 (the port allows 500), replay-safe request ids, one reveal per token, no proxy.
- Six decisions are listed for the owner; the design docs only link the draft until it is reviewed. The Solidity was not compiled and nothing is deployed.

## 2026-12-20 - Owner accepted the B-06 decisions
- No upgrade proxy; holder transfers blocked behind a one-way switch; a burn skips an already burned token; the reveal anchors the metadata file hash; batches of at most 100; 2-of-3 multisig admin key.
- Recorded in the spec and design docs. Documentation only; the review of the whole spec before deployment is still open.

## 2026-12-21 - Card metadata generated per card (CAT-09)
- Each card now gets an ERC-721 metadata file made by the platform, so the three template fields `metadataSchemaVersion`, `metadataUri` and `metadataHash` are gone from the database, API, portal, guide and seed. `collectb-adc` owns the new write-once table `card_metadata` (random public token, storage key, SHA-256 of the RFC 8785 canonical file) and generates the file in two steps: the intent row in the transaction that creates the card, the file after the commit. The file goes to a private area of the brand through new `storePrivate`/`readPrivate` on `MediaStoragePort` (local and S3 adapters).
- A pack mint now waits, still pending, until every card of the pack has its file. `GET /api/v1/card-metadata/{token}` is public and returns the file only for an issued card whose pack is opened; every other case is the same 404, so a sealed pack's files cannot be found. Decisions taken with the owner on 2026-12-20; the rest followed the architect's recommendations (recorded in `mvp-architecture-validation.md`).
- Verified: new `CanonicalJsonTest`, `CardMetadataDocumentTest`, `MediaObjectKeysPrivateTest`, `CardMetadataIT` (sealed vs opened, mint gate with a storage outage, write-once, concurrent writers, hash matches); portal tests and build. Local databases need `docker compose down -v` because template columns were removed in place.
- Reviews: code review fixed the public read holding a database connection during storage I/O (query now in its own short transaction), a storage failure for an opened card (now 503 `no-store`, never a 500 or a different 404 for sealed cards), a pack card with no metadata row (now holds the mint back) and the trigger's cascade check (now "the card row is already gone"). Security review found nothing above low; the public file is cached one day, not as immutable, so a voided pack does not stay visible. Not done, for follow-up: fail startup in production without a CDN image address or without `collectb.card-metadata.enabled`; rate limit or CDN in front of the endpoint; the mint must never carry the token.

## 2026-12-24 - Project agents run on Opus 5.6
- Owner request: `architect`, `code-reviewer`, `security`, `test-runner` and `ux` in `.claude/agents` now name `claude-opus-5-6`. Four of them followed the session's model before; `test-runner` was on Haiku, so its runs now cost more.

## 2026-12-24 - One 3D pack at a time on Packs on sale (CP-PACK-3D)
- Owner request: the grid on `/packs` is now one realistic foil booster, turned left and right (buttons, arrow keys on the stage, swipe) to reach the others. `src/components/pack/`: the shape is worked out in code (filled film, serrated ridged seals, creases, back fin), the print is drawn per pack (six palettes, three patterns, name, odds on the back) and the cover shows up to three published cards of the set of a rarity the pack can hold, or a drawn gem when there is no usable artwork. No trade dress of a real brand is copied. Three.js was already a dependency; it loads only on this page.
- Pressing the pack twice (once from the keyboard) flips it three times and rips it; face-down cards come up. In the shop this is only a preview: nothing is held, bought or drawn, and the page says so. `/profile/packs`, where a bought pack is really opened, is unchanged.
- `?page=` is now the pack's place in the list (was a page of nine), so sign-in and checkout come back to the same place; if an earlier pack sells out meanwhile, that place is the next pack. Price and Buy come before the odds, and turning waits while a pack is being held. Reduced motion skips the flips; without WebGL the printed front is shown as a picture.
- Verified: portal tests (new for the shape, the stage and the viewer), lint, build, and in the browser at phone and desktop size, light and dark, against a stand-in API with the seeded artwork. Code review found that a rip could carry over to the next pack while it loaded, fixed with a test; the UX review's six suggestions were applied. NOT done: a run against the real API, and the frame rate on a real phone.

## 2026-12-24 - The start script installs new portal packages (DEV-NPM)
- After the 3D pack merge the collector portal failed with "Can't resolve 'three'" in an existing checkout: `scripts/dev.ps1` ran `npm install` only when `node_modules` did not exist. It now installs, for both portals, whenever the hash of `package-lock.json` differs from the one kept in `node_modules/.collectb-lock-hash` after the last install. A hash and not file dates, because git gives the file a new date on every branch switch.
- A portal that is already running is left alone, with a warning to stop and start it when its packages may be out of date: npm cannot replace files a running server holds open on Windows.
- Verified: the script's own functions in Windows PowerShell 5.1 against a throwaway npm project (missing, unchanged, only the date changed, new package, no hash yet, failing install, running portal). Every existing checkout installs once more on its next start. NOT done: a full start of the stack with the changed script.

## 2026-12-26 - Per-card release flag in the contract draft (D-14)
- Owner request. In `docs/design/contracts/ICollectb.sol` the one-way switch for all holder transfers is replaced by `release`, which marks one revealed card and moves it to the collector's wallet; the spec and design docs say the same.
- The operator can still move or burn a released card, as before. That, the refund-window rule and whether to offer withdrawal at all stay open in D-14.
- Security review: no critical or high finding. Its points are in the spec: a separate releaser key, checks and a reservation around a withdrawal, rules for `to`, and exceptions for released cards where the spec said the platform is the only mover.
- Documents only: nothing calls it, and the interface is not compiled (as before).

## 2026-12-26 - No self-custody for now (D-14)
- Owner decision: collectors cannot withdraw cards for now; it may be enabled after the contract is deployed. `RELEASER_ROLE` is not granted at deployment.
- Still to settle before deployment, because the contract cannot change afterwards: the operator's power over released cards, and royalties. Documents only.

## 2026-12-26 - The platform keeps its power over released cards (D-14)
- Owner decision: the platform may still move or burn a released card, for exceptions such as theft, fraud or a court order, with two people approving each use.
- The draft contract already allows it; the two approvals are for the off-chain flow, not built. Documents only.
- Owner decision, same day: no royalties; the contract does not provide ERC-2981.

## 2026-12-27 - Design for sending a card and bidding for one (TR-00)
- Owner request: a collector can send a card from their collection to another collector, and can bid for a single card, since brands sell only packs. Design and mock-ups: `docs/design/collector-trading.md` and `.html`. Nothing is built.
- Sending is recommended first: it proves reserving and moving one card without money. Bids stay on the mock provider until the lawyer and the payment provider answer, because resale can also affect pack sales.
- Architect review changed the draft: ownership-first for single cards is a new decision, a card must wait for the unconfirmed transfer of its pack, and the trade order belongs in commerce.
- Nine product choices are proposed and wait for the owner. Mock-ups checked in a browser at phone and desktop width; documents only, so no test suite was run.

## 2026-12-27 - Owner decisions on sending a card (TR-01)
- The owner accepted three TR-00 choices: ownership of a single card moves in the ledger first and the chain follows (this replaces the confirm-first rule), cards from a new pack may be sent at once, and a gift recipient needs only an active account.
- The other choices concern bids and stay open. Documents only.

## 2026-12-27 - Reserve one card (TR-02)
- New table `card_reservation` and `CardReservationService` in `collectb-adc`: at most one active promise per card, only for a card that can move, and the ledger refuses to move or close a reserved card for anything else.
- A card also waits for its pack's unconfirmed chain transfer; moving it first would make that transfer fail for ever. Tested in `OwnershipLedgerIT`.

## 2026-12-27 - Move one card in the ledger (TR-03)
- `CardTransferService` moves a reserved card, uses the reservation up and writes `card_transfer`, written once except for its chain progress. The card is checked again under its lock, so one frozen meanwhile stays put. Tested in `OwnershipLedgerIT`.
- `AcquisitionType` stays TRANSFER for a gift.

## 2026-12-27 - Single-card transfers on the chain (TR-04)
- `CardTransferOrchestrator` follows the pack-transfer pattern (`collectb.card-transfer.enabled`, on in development): idempotent keys, a new key only after a recorded failure, one `card_transfer_stuck` alert, and it waits for a frozen card or a suspended recipient.
- The demo cards got tokens on the pretend chain, so they can be sent too. New changelogs 022 to 025 are appended, so a local database needs no reset. Tested with the gift flow in `CardGiftIT`.

## 2026-12-27 - Collector code (TR-05)
- Each collector has a random 12-character code (about 59 bits), made when first asked for and replaceable; the old one stops working at once. It is the only way to name another collector. Tested in `CollectorCodeIT`.

## 2026-12-27 - Send a card to another collector (TR-06)
- Offer to a code, accept, decline, cancel, expiry after 7 days (always on, so a card never stays reserved when sending is switched off). Per sender: 10 open offers, 30 a day, 10 attempts a minute. Accepting checks both collectors, the card, its pack's payment and the time again in one transaction.
- An unknown and an ineligible code get the same answer, and only for a card the sender can really send. Neither side sees the other's name or id. Events `card.gift-offered` and `card.transferred` hold ids only.
- The endpoints exist only where the chain job runs. The checkout's per-account limiter became the shared `RequestRateLimiter`. Reviewed for code and security; the small findings are fixed. Verified by `CardGiftIT`, including simultaneous offers and answers, and the full backend suite.

## 2026-12-27 - Screens for sending a card (TR-07)
- Collector portal: "Send this card" in a card's details, a new Offers section under Profile with a count in the menu, and the collector code on Account. A card on offer reads "Offered"; a received one reads "Confirming" until the chain agrees.
- On-screen help explains each step; no guide describes the collector portal, so none changed. The ux review's suggestions are applied. Verified with Vitest, lint, the production build and a live run with two collectors.

## 2026-12-27 - Community design: a chat room for each brand (CM-00)
- Owner request. Decided in chat: any signed-in collector may take part, under a new unique nickname (never the display name); the brand moderates its own room and the platform every room; posting from age 13.
- Design in `docs/design/community-chat.md`: a new `collectb-community` module, polling before live connections, message numbers that follow commit order, and safety rules because adults and teenagers share rooms. The owner accepted the six smaller proposals the same day. Off in production until a lawyer has looked at it.
- Checked against the code by the architect agent and its findings fixed. Documents only; nothing is built.

## 2026-12-27 - Public nickname for collectors (CM-01)
- A collector chooses a unique nickname on the Account page (`PUT /api/v1/collectors/me/nickname`), changeable every 30 days. The display name is prefilled with a real name at sign-up, so it is never shown to others.
- Each nickname keeps one row for good, so claiming one is a single atomic statement; a given-up name stays with its last owner for 90 days. Brand names (through `ReservedNicknamePort`) and platform words are refused with the same answer as a taken name.
- New changelog 026 is appended, so a local database needs no reset. Verified by `CollectorNicknameIT`, including simultaneous claims, and portal tests.

## 2026-12-27 - Community module and rooms (CM-02)
- New `collectb-community` without sibling dependencies; `ChatBrandPolicy` and `ChatParticipantPolicy` are answered by adapters in platform-api. A room follows its brand's licence (open, read-only, none); nothing is stored for a room until somebody writes.
- Only collectors with `CHAT:PARTICIPATE`, an active account and no birth date under 13 may enter, checked in the database on every request. The brand and platform permissions come with their screens (CM-08, CM-09).
- Off by default (`collectb.community.enabled`), on in development. Verified by `ChatRoomIT` and `ChatSwitchTest`.

## 2026-12-27 - Writing and reading in a brand's room (CM-03)
- Post, read and delete one's own messages, after accepting the community rules. Text only, 500 characters; links, e-mail addresses, phone numbers and blocked words are refused, because adults and teenagers share rooms. One message every 3 seconds, 20 in 5 minutes, across all rooms.
- Every change to a message takes the next number under the room's row lock, so "what changed since N" cannot miss one; a repeated send with the same client id is one message. Others see the nickname only, or "Former collector" after the account is closed.
- The blocked-words list in `application.properties` is a short start, also used for nicknames; the full one is needed before real users. Verified by `ChatMessageIT` (with simultaneous writers and a reader) and `MessageCheckTest`.

## 2026-12-27 - Community screens in the collector portal (CM-04)
- "Community" in the menu lists a room per brand; a room shows messages, asks for changes every 4 seconds (15 when quiet, not at all in a hidden tab) and has the box to write in, or the one thing missing before it can be used (birth date, nickname, rules). Collections link to their brand's room.
- Shown in development, elsewhere only with `NEXT_PUBLIC_COMMUNITY_ENABLED=true`; the nickname form in Account follows the same switch. Verified by `ChatRoom.test`.

## 2026-12-27 - Review fixes for brand chat (CM-01, CM-03, CM-04)
- Security and code review found nothing critical. Fixed: a phone number could be a nickname; "Pokemon_Support" and "Adm1n" passed; the contact check missed other dashes, digits of other scripts and domains in other alphabets, and took "12/27/2026 10:30" for a phone number; refused posts and repeated deletes were not limited (now 60 requests a minute per person).
- In the portal: text typed while a message was being sent was lost, a deleted message could come back with an older page, and the room could open at its oldest message. After the UX review: Send beside the box, refusals in the error colour, and a way back to the chat from Account.
- A person who wants to can still get around the contact check, so reporting (CM-05) stays a condition for real users. Verified by the full backend suite before the fixes, the chat and collector tests after them, and by using a room in the browser.

## 2026-12-27 - My collection is grouped by brand
- Owner decision: a collector's items from several brands are no longer mixed in one grid. Each brand has its own section with its name and item count, newest item first, and the brand of the newest item comes first. The rarity filter works across the sections; a brand with no match is left out and the others keep their order.
- `GET /api/v1/collectors/me/adcs` now returns `brandName`, whatever the brand's license status, so an owned item keeps its brand after the brand stops being public. The item detail uses it instead of the public brand route.
- Verified with the full backend suite, the portal tests, lint and build, and in a browser at phone and desktop widths against a mock API with three brands.

## 2026-12-27 - Reporting and blocking in brand chat (CM-05)
- A collector can report a message with a reason. Three people's reports hide it from everybody, a threat or child-safety report at once; accounts younger than 24 hours hide nothing. Added to the design: one person's urgent reports hide at most 5 messages a day, or one person could silence a room.
- Blocking is one way, for every room, and undone on the Account page. Nobody learns who reported or blocked, or whether a message was hidden or deleted.
- Nobody can decide on a report yet: that is CM-06 to CM-09. Until then an urgent report leaves a warning in the server log with the message id. New changelog 028, so a local database needs no reset. Verified by `ChatReportIT`, `ChatRoom.test` and `BlockedPeople.test`.
- The security and code reviews found that the daily limit could be got around by reporting again after a day or in several rooms at once, and that blocking the author of a removed message told who wrote it. Both fixed; the report form can now block in the same step, before the report hides the message.

## 2026-12-27 - Seed brand users renamed, assaf added
- Owner request: the development seed has a new Pokemon brand admin, `assaf@example.com`. `reviewer@example.com` is now `breviewer1@example.com` and `Satoshi@example.com` is now `breviewer2@example.com`, still the author of the sample catalog and packs.
- The seed was edited in place (pre-release rule), so an existing local database must be recreated: `scripts/dev.ps1 -ResetDb`.
- Verified with the full backend suite; a new test signs in as `assaf@example.com` and checks the Pokemon role.

## 2026-12-27 - No platform earnings on sales between collectors (TR-00)
- The owner decided that the platform takes nothing when one collector buys a card from another (choice 3 of the bid design). Mock-ups and documents changed; nothing is built.
- Still open in that choice: a brand share, and who pays the payment provider's charge for each sale.

## 2026-12-27 - No waiting times for sales between collectors (TR-00)
- The owner decided that a card can be sold at any time after its pack was bought, and that the seller can withdraw the money whenever they want (choice 4; this replaces the proposed 14 days for each). Documents and mock-ups only.
- Recorded risk: cards bought with a stolen payment card can be sold and the money withdrawn before the chargeback. To be revisited before real payments.

## 2026-12-27 - Bids decided, with test payments only (TR-00)
- The owner accepted the remaining bid choices: test payments only, the card charge taken from the seller at cost and shown first, no brand share, the new owner keeps a card whose pack payment is disputed, sellers pass the age and place checks, 10 open bids, US dollars.
- Who is the seller on the receipt and who handles tax went to the lawyer's list (PK-06), at the owner's request. Documents only.

## 2026-12-27 - Bids and owners' answers (TR-09)
- New module `collectb-market` and the `market` package in the API: place and withdraw a bid, an inbox worked out from the cards an owner can sell at that moment, answers with one exact card, "Not interested", expiry. Buyers and sellers pass the same account, age and place checks.
- The seller sends back the amount they were shown; a different charge is refused. The example charge is 2.6% plus 10 cents (`SaleCharge`), to be replaced with the real provider's.
- `collectb.market.enabled` is on in development only; startup fails if it is set outside development and test. Tested in `BidIT`, including that a sealed pack never shows through.

## 2026-12-27 - Payments for sales between collectors (TR-10)
- `trade_order` in Commerce holds one sale of one card with its one payment, apart from the pack purchase tables, so pack payments are unchanged. `TradeService` follows the purchase rules: authorize, check again, capture, hand over; void or refund when that fails; recovery and reconciliation for lost reports.
- `PaymentEventRouter` is now the one entrance for provider reports. Mock provider only. Tested with TR-11 in `TradeIT`.

## 2026-12-27 - Choose an answer, pay, get the card (TR-11)
- The buyer picks one answer, which reserves the card for 10 minutes; after payment the card changes owner, the bid closes and the chain follows through the TR-04 job. If the card cannot move any more, the buyer is refunded and the bid opens again.
- At most 10 unpaid reservations in 24 hours, so nobody can block other people's cards. Neither side learns who the other is. Tested in `TradeIT`: two buyers at once, time running out, failed, late, lost, repeated and reordered reports, a card frozen and a seller suspended before and after the money is taken.

## 2026-12-27 - Seller proceeds and pretend withdrawal (TR-12)
- A seller's balance is every completed sale not paid out yet: the price less the card charge, available at once. Withdrawing takes all of it, once, with an idempotency key. Money that went back to the buyer, or that the provider contradicts, is held; a suspended account's money waits.
- Only the mock provider can pay out, so no money moves. Tested in `TradeIT`, including two withdrawals at once.

## 2026-12-27 - Bids in the collector portal (TR-13)
- Each card in Collections has its own page with "Bid for this card". Offers now shows bids for the collector's cards, their own bids with the cards offered, cards they offered to sell, and the money from sales with a pretend withdrawal. A chosen card is paid for at `/checkout/card?trade=`. The seller sees the card charge and what they receive before offering.
- Where bidding is switched off none of it shows: the endpoints are absent, and `GET /api/v1/catalog/bidding` tells the page of a visitor.
- The help is on the screens themselves; no guide describes this flow. Vitest, lint and the production build pass.

## 2026-12-27 - Review fixes for bids and sales (TR-09 to TR-13)
- Code and security review: a card whose pack is refunded while its sale runs is no longer sold (checked again before the money is taken and before the card moves), and its cards leave the lists. Declined payments now count towards the 10 unpaid cards a day. An answer whose card is gone no longer hides the bid from its owner. Stuck sales count in the reconciliation report.
- UX review: the outcome of a press takes the focus and comes into view, disabled buttons look disabled, "Buy" says it only reserves, hiding a bid asks first, and running bids come before bids to answer.
- Before real payments: a rule for a sale refunded after the seller withdrew, payment screening, a second check when withdrawing, and a daily limit on answers.
- Four Java crash logs that were committed by mistake on 2026-12-15 are gone.

## 2026-12-27 - Seed users: assaf is a collector, admin and brand users renamed
- Owner request: `assaf@example.com` is now a second collector with a profile and an empty collection, no longer a brand admin. `admin@example.com` is now `padmin@example.com`; `breviewer1` and `breviewer2` are now `buser1` and `buser2`, email and display name.
- The seed was edited in place, so an existing local database must be recreated: `scripts/dev.ps1 -ResetDb`.
- Verified with the full backend suite; the seed user test now checks that `assaf@example.com` is a collector only.

## 2026-12-27 - Moderation API for brand chat (CM-06)
- Brand Admins moderate their own room, platform admins every room: remove, release, close reports, mute, ban, lift, slow mode and a log that is written once. Only the platform restores, answers appeals and restricts somebody in all rooms, which needs a fresh second factor. No screens yet.
- Rules settled while building: the brand never learns of threat, child-safety or nickname reports; what the platform has undone the brand cannot do again over the same message; the person is told the reason, never the moderator's note.
- Posting reads mutes and bans after taking the lock that every mute and ban takes, so nothing gets in once a ban is there; tested for one room and for all. Changelogs 027 and 028 were edited in place (pre-release rule) and 032 is new, so a local database must be recreated: `scripts/dev.ps1 -ResetDb`.
- Security and code review found no way into another brand's room, but ways around the platform's last word (banning over a restored message, lifting and banning again during an appeal, muting again after a mute that had run out was reversed) and a leak of platform-removed text through the brand's log. All fixed with tests, as were an appeal answered twice at once, restrictions beyond the first 100, and a gap in the portal's history after an old message is restored.

## 2026-12-30 - Brand applications are deferred (D-08)
- The loop took the card's recommended option: no application workflow in the MVP, because brands are few and each comes with an agreement. Platform Admins keep creating brands. BA-01 to BA-05 are deferred; BA-06 (suspend, reinstate, revoke) stays and no longer waits for them.
- Decision record in `mvp-architecture-validation.md`; the main design doc says so where it describes the workflow.
- `.claude/loop.md` now covers the whole board except PR-01 and PR-02 (owner, in chat).

## 2026-12-30 - Continuity: exports first (D-10)
- The loop took the card's recommended option: build X-01 to X-04 and R-03; escrow, successor operator and step-in rights are contracts, not code.
- Each TBD-CP item is now decided or parked with an owner and a time to look again. Card metadata stays in object storage only: there are no passport snapshots yet that could be published elsewhere.

## 2026-12-30 - Which identity events are audited (D-11)
- The loop took the card's recommended option, an append-only table in a new `collectb-audit` module, and listed the event names and fields.
- One change: audit rows do not go through the outbox. D-07 keeps personal data out of outbox events, and an audit row holds an IP address.
- What was typed in a failed login for an unknown account is not stored: people type passwords into the wrong field.

## 2026-12-30 - A pack is minted in random card order (PK-34h)
- A pack's mint batch followed the draw. A real contract numbers tokens in batch order, so the token ids of a sealed pack would have shown which slot, and so which rarity odds, each card came from. The batch is now ordered by the cards' random ids. Nothing had leaked: only the sandbox chain is in use.
- `pack_mint_item.position` is gone, since nothing sent to the chain may follow it. Changeset 017 was edited in place (pre-release rule), so a local database must be recreated: `scripts/dev.ps1 -ResetDb`.
- The security review found one more place: warnings about missing card metadata files could list a sealed pack's cards in draw order. They now go by card id too.
- Burns and transfers already went by card id. A new test in `PackOpenIT` sets the draw against the id order; it failed on the old code.

## 2026-12-30 - Bid and send-card tests wait for the focus
- `BidForm.test.tsx` checked the focus as soon as the confirmation appeared, sometimes before the effect that moves it had run, and failed CI on an unrelated PR. It and `SendCard.test.tsx` now wait for it. Tests only.
- Not reproduced locally (24 parallel runs passed before the fix, and 24 after); the CI log shows the text present and the focus not yet moved. All portal tests pass.

## 2026-12-31 - The audit log and its writer (E-03)
- New module `collectb-audit` with the `audit_event` table (changelog 033) and `AuditWriter`. A change is recorded in its own transaction; failures and refusals in one of their own. Nothing writes to it yet: that is E-04, reading is E-05.
- Written once: the writer has no update or delete, and triggers refuse both. The application's own database login still owns the table and could switch them off (PK-26).
- Values must look like an id or a state, so an e-mail address or a long token is refused. D-11 gained an actor type for somebody unknown.
- New table, so no database reset is needed.

## 2026-12-31 - Identity events go to the audit log (E-04)
- Recorded: sign-ins, failed sign-ins, sign-outs, tokens, accounts, roles, permissions, the second factor, refusals of signed-in users (with the brand) and platform staff opening users or collectors. What is typed for an unknown account is not stored.
- If the log cannot be written there is no sign-in, token, change or privileged read; a refusal stays a refusal.
- Permission keys must be RESOURCE:ACTION, at most 64 characters. The login API no longer holds a database connection while it checks a password.
- The reviews found events without an entry; now recorded too: collectors suspended or closed by staff, brand user lists, renames, new roles, replaced recovery codes, every other 403. The application log no longer holds the typed e-mail address of a sign-in.
- The full test run found that a stepped-up token could not be read back from the store (a Long was not allowed), so nobody with a second factor would have got one; fixed and tested. Neither portal can revoke tokens (public clients), so TOKEN_REVOKED has no caller yet.
- Left: recording brand and template decisions (E-10), reading the log (E-05), a limit on sign-in attempts before public launch.

## 2026-12-31 - Platform administrators can read the audit log (E-05)
- `GET /api/v1/audit-events` with filters by actor, object, action and time, newest first; `GET /api/v1/audit-events/{id}` for one entry. API only, no screen yet.
- Needs `AUDIT_EVENT:READ` and a platform-wide role, because the log covers all brands. Only PLATFORM_ADMIN has the permission.
- People are ids; the IP address and browser are shown for one entry at a time. Every read is recorded with what was looked for.
- Pages follow the last entry seen, because reading adds entries itself.
- Both reviews found that an invalid filter value was repeated in the error answer, which a browser shows as HTML (reflected script). Fixed here with a fixed plain-text answer and a test; older controllers with the same pattern are SEC-04. Verified with the full backend suite and AuditEventControllerIT.

- Left: recording brand and template decisions (E-10), reading the log (E-05), a limit on sign-in attempts before public launch.

## 2026-12-31 - More filters on Collections and My collection
- Collections: search by brand or collection name, brand, "With packs on sale". A collection's cards: search, rarity, sort. These are in the address; search, rarity and sort are answered by the public API (new `q`, `rarity`, `sort` and `.../rarities`), over released content only.
- My collection: search (name or serial), brand, collection, status, how I got it, duplicates only, sort within each brand, beside the rarity chips. Filtered in the browser, which already holds every card; the Vault now returns `collectionId`, `collectionName` and `rarityLevel`.
- "Rarest first" follows the brand's own rarity order, not the fixed name list the card frames use.
- Verified: 61 targeted integration tests, 194 portal tests, lint, build; code and ux reviews; screens checked against a stand-in API, not the real one. Left: keep My collection's filters across a reload, apply typed search text when a dropdown changes, one ungrouped list when sorted.

## 2026-12-31 - Error answers no longer repeat what was sent as HTML (SEC-04)
- A test over all GET endpoints showed the problem was real: brand, catalog, pack, user and admin addresses repeated markup from the link in an error page a browser reads as HTML or SVG.
- Two central fixes instead of one per controller: every text answer is plain text, and a value of the wrong type is answered with the parameter's name only. The separate handlers in the audit and public catalog controllers are gone.
- Spring's own general error page stays HTML for a browser; it escapes what it shows.
- Verified with ErrorAnswersIT, which failed before the fix and covers new GET endpoints by itself.

## 2026-12-31 - Limit on wrong passwords (SEC-03)
- After 5 wrong passwords in a row an account takes no password for 1 minute, then 2, 4, 8 and at most 15. The login page and the login API share the limit; the login page says so in its error text.
- The answer is the same for a wrong password and an unknown, closed or paused account. The login API answered a closed account differently before; fixed.
- A limit per address (300 in 15 minutes) applies to public addresses only: behind the portal proxies everybody has the proxy's address. Forwarded headers must be configured before launch.
- Of the attempts refused in a pause only the first goes to the audit log, because its rows cannot be deleted.
- Both reviews found a way around the limit: a capital I with a dot (U+0130) in the address matched the same account in the database but had its own counter. The account is now looked up by the same form that is counted. Also fixed: an outage looked like a wrong password in the login API (the login page followed with SEC-10), impossible names and empty passwords cost memory and audit rows, and registering from an address over its limit answered 401.
- Left: somebody who keeps guessing can keep an account paused while they go on (SEC-05); registration still tells whether an address is taken (SEC-07). Verified with SignInLimitTest, SignInLimitIT, LimitedAuthenticationProviderTest and the full backend suite.

## 2026-12-31 - Brand and template decisions in the audit log (E-10)
- A brand's change of license status and a template's approval, publication and retirement are recorded with the brand, who decided, and the status before and after.
- The entry is part of the change: neither exists without the other. Setting a brand to the status it already has records nothing.
- Collectb-brand and collectb-catalog now depend on collectb-audit, like identity and collector. Decisions on collections and packs are not in D-11's list and are not recorded.
- Both reviews found that two overlapping decisions could overwrite each other and leave the log disagreeing with the stored status. Every change to a template and the brand status change now lock the row before checking its status, so the second one waits and sees what the first one left.
- Verified with LifecycleAuditIT (its overlap tests fail without the lock) and the full backend suite.

## 2026-12-31 - Audit log page in the admin portal (E-11)
- Platform administrators can search the audit log by action, person, object and time, load older entries, and open one with its IP address, browser and what changed. The browser text comes from the caller and is shown as text only.
- `GET /api/v1/me` now has `platformWide`, because the API asks for a platform-wide role besides the permission; without it a brand user with the permission would see a menu entry that only refuses.
- The details of a user in **Users** now show the user's id, which the search needs. New platform guide "Read the audit log". People stay ids, as D-11 decided.
- Verified with the portal's tests and build, BrandPortalControllerIT, and in a browser against a stand-in API with made-up entries, not against the running stack.
- Reviews: failed sign-ins name nobody under "Who", so the page says how to find them; only whole ids are searched, and an e-mail address is never sent; the public guide no longer says which refused sign-ins are left out. Older gaps are on SEC-08, a link from a user's details on E-12.

## 2026-12-31 - The visitor's address behind our proxies (SEC-06)
- New setting `collectb.web.trusted-proxies`: only the proxies named there are believed when they say where a request comes from. The limits on wrong passwords and second-factor codes per address and the audit log then use the visitor's address. Empty by default, because the hosting is not decided.
- Unclear entries, host names and networks of everybody stop the start. Spring's own forwarded-header support is pinned off: in Kubernetes it would turn itself on and believe every private address.
- Found on the way: the collector portal's proxy does not add the visitor's address but passes on what the visitor sent, so it may be named only behind a load balancer that adds it. Written down in the design doc and the portal's README.
- Verified with TrustedProxiesTest (a real connection to a small server) and TrustedProxiesIT (the whole API: the limit and the audit entry).
- Reviews: no header trick gets past a correctly named proxy. Fixed: `server.tomcat.remoteip.*` would have turned on Spring Boot's own, looser support unnoticed; the pinned setting was an older name that Spring Boot 4.4 drops; `0.0.0.0/00` passed. Left for SEC-09: addresses with a port, and IPv6 networks in the second factor's limit.


## 2026-12-31 - Two filter gaps in the collector portal
- My collection's filters and sort are kept for the tab (sessionStorage), per account, so a reload or a visit to another page keeps them.
- On the Collections pages, search text typed but not submitted now goes along when a dropdown or checkbox changes.
- Verified: 199 portal tests, lint, build. No screen or text changed, so no ux review or guide edit.


## 2026-12-31 - A guesser cannot keep the owner out of their account (SEC-05)
- After a sign-in on the login page the browser is remembered for that account (random token in a cookie for `/login` only, its hash in the new table `remembered_browser`). `SignInLimit` counts wrong passwords from such a browser apart from everybody else's, with the same limit.
- Decided by the loop (the card's recommended option; the numbers are its own): 90 days after the last sign-in, 10 browsers per account, 5 accounts per browser. The cookie replaces neither the password nor the second factor. A right password now clears only the count it was typed under, so the owner signing in from a remembered browser gives a guesser no new tries.
- From a new browser the owner still waits out the pause. Changing a password, once it exists, must forget the remembered browsers.
- Verified with RememberedBrowsersIT through the real login page (stolen, made-up, expired and planted cookies).
- Reviews: no way to more tries than one count per really remembered browser. Fixed: others at the same address could still shut the browser out, planted junk could hide the real token, and a stolen token lived on; each sign-in now replaces it.


## 2026-12-31 - Tokens out of the browser console, audit permission on platform roles only (SEC-08)
- The admin portal's sign-in library no longer writes access and refresh tokens to the browser console (`showDebugInformation` was always on).
- `AUDIT_EVENT:READ` and every `PLATFORM_` permission can only be granted to a role of type PLATFORM, and none of them can be renamed or be the new name of another. The security review found the wider gap: `PLATFORM_IDENTITY:MANAGE` on a brand role would have let its holders make themselves platform administrators. Compliance staff will need a PLATFORM role to read the log.
- Verified with IdentityAuditIT and a portal test that renews a token through the real library and watches the console.

## 2026-12-31 - Limit on registrations, and sign-in leftovers (SEC-10)
- At most 30 registrations an hour from one public address (`RegistrationLimit`), then 429, which the collector portal shows. This is the part of SEC-07 that needs no e-mail provider; registration still tells whether an address is taken. The numbers were chosen by the loop.
- An address with a control character inside, or longer than the column, is refused at registration and when an administrator creates a user. An address pasted with a tab or line break at the end can sign in.
- During an outage the login page says that signing in does not work, instead of calling the password wrong.
- Apart from this card: `TradeIT` and `BidIT` set deadlines to exactly now by the database's clock, while the API uses its own; TradeIT failed once in a full run. They now set them a minute back.
- Verified with RegistrationLimitTest, RegistrationLimitIT, SignInLimitIT and the collector portal's tests, lint and build.
- Reviews: the 429 and the outage page say nothing about an account. Fixed: proxies in 100.64.0.0/10 counted as public, which would have given all visitors one limit; the length of an address was checked before lower-casing it; refused registrations and taken e-mail addresses went to the application log; clearer texts, and the login page's messages are now tied to the email field for screen readers.

## 2026-12-31 - Before a proxy is trusted (SEC-09)
- When a trusted proxy sends something else than a plain address (one with a port, or `unknown`), the API warns in its log, at most every 10 minutes and without the value. The value is not repaired, as the card recommended.
- The second factor's limit per address counts a public IPv6 /64 network as one, like the sign-in limit.
- The session cookie is `Secure` everywhere except in development. Checked on a running server: redirects are relative, so none depends on http or https; the OAuth protected-resource metadata still does (found by the security review, SEC-12). The load balancer must send `Strict-Transport-Security`.
- Apart from this card: `BrandCommercialTermsIT` failed once in a full run, because two times fell into the same step of the computer's clock. It now takes the earlier time a second back.
- Verified with TrustedProxiesTest, TrustedProxiesIT, SessionCookieTest, MfaAttemptThrottleTest and BrandCommercialTermsIT.

## 2026-12-31 - From a user's details to the audit log (E-12)
- Users > Details has two links for people who may read the log: everything the person did, and everything about the account with failed sign-ins. Two, because a failed sign-in names nobody under Who.
- The audit log page searches for the ids in its address, says whose entries it shows, and keeps the address in step when somebody goes on from an entry, so a reload or the Back button shows the same. Something typed never goes into the address.
- Reviews: the guide had promised to show who tried to sign in, which the log cannot know; the address stayed behind after going on to another person; the page did not say whose entries it showed. Not done: reopening the same person's details on the way back.
- Verified with the portal's tests and production build. Not looked at in a browser: the local stack was not running.

## 2026-12-31 - Permissions over all brands stay off brand and collector roles (SEC-11)
- Every permission ending in `_ANY`, and `PAYOUT:RUN`, `PACK_SALE:REFUND`, `PACK_MINT:OPERATE` and `PURCHASE_RESTRICTION:MANAGE`, can only be given to a role of type PLATFORM, SUPPORT, COMPLIANCE or SERVICE, and not be renamed. Their checks do not ask for the brand. The card said to refuse the types BRAND and COLLECTOR; a role's type is free text, so the allowed types are listed instead.
- The collector portal keeps a started sign-in (with its PKCE verifier) in the tab's sessionStorage, no longer in localStorage. Silent renewal is not affected: the library's hidden frame only hands its address to the page, which reads the stored state itself (read in the library's source, not tried in a browser).
- Reviews: three seeded staff permissions that nothing checks yet joined the list (`SUPPORT_USER:VIEW`, `COMPLIANCE_AUDIT:VIEW`, `SERVICE_API:INVOKE`). Accepted: whoever starts signing in from two tabs at once can see "Sign-in failed" once, because the server remembers only the last started request; trying again should work.
- Verified with IdentityAuditIT, and the collector portal's tests, lint and build.

## 2026-12-31 - Public addresses must be https in production (SEC-12)
- The OAuth protected-resource metadata, and the pointer to it in a 401, name the configured issuer address, no longer the scheme and host of the request.
- `PublicAddressGuard` refuses to start outside the development and test profiles unless `collectb.oauth2.issuer-uri` and `collectb.card-metadata.public-api-url` are https with a public host name: no IP address, no name for local use, and not unset. Nothing checked this before. The loop took the card's recommended option.
- Reviews: `/userinfo` has a chain of its own and was missed at first; the guard checked only the exact names prod and production. Both fixed. Left for SEC-13, older and needed before the first deployment: both portals are registered with redirect addresses of the visitor's own computer in every profile, where Spring accepts any port, so a program there could obtain a 15-minute access token of somebody signed in.
- Verified with PublicAddressGuardTest and ProtectedResourceMetadataIT.

## 2026-12-31 - Digital passport with versions that never change (A-10)
- Each minted card has a `digital_passport` and append-only `digital_passport_version` rows. The database refuses to change or delete a version, checks its hash, and lets the passport change only with its next version.
- Version 1 is made just before the mint is sent, and its hash replaces the stand-in that was sent so far. A refund of a sealed pack revokes the passports with a version 2.
- The loop chose: the snapshot names no template, serial or owner, so it reveals nothing of a sealed pack; a transfer makes no version; snapshots are kept in the database, not in object storage as first designed, so that they commit with the mint. No endpoint yet (R-02).
- The schema is new: recreate local databases. A mint in flight in an old one has no passport and would stop.
- Reviews: no leak found, nothing above low in the code. Added: the database also refuses a new version that does not fit its passport, a temporary table cannot fool the guards, and a card is not minted when its registry entry no longer matches its passport. Dropped the unused column for who made a version. SEC-14 does the same for two older tables.
- Verified with DigitalPassportIT, PackOpenIT and PackRefundIT.

## 2027-01-01 - The portals' public addresses come from settings (SEC-13)
- A sign-in returns only to the origins in `collectb.oauth2.clients.admin-origins` and `collector-origins`. Before, both portals were registered with addresses of the visitor's own computer in every profile. The development profile now names those; nothing else does. An unused third address of the admin portal (port 8080) is no longer registered.
- `PublicAddressGuard` checks both settings outside development and test. A portal already stored with other addresses than the settings name stops the start, before the web server takes a request; the message gives the values to store. It is not corrected by itself.
- The collector portal's build stops unless `NEXT_PUBLIC_ISSUER` and `NEXT_PUBLIC_BRAND_PORTAL_URL` are public https addresses and `PLATFORM_API_URL` is set. `npm run build:check` builds with made-up addresses, for CI and for checking a change. The loop took the card's recommended option.
- Reviews: origins a browser would write differently (`:443`, a final dot) are refused, and the guard is skipped only when every active profile is development or test; `development,staging` skipped it before. Left for SEC-15: without any profile the API runs as development.
- Verified with Oauth2ClientSeederTest, PublicAddressGuardTest, the sign-in flow tests, and the collector portal's tests, lint and both builds (without addresses it stops).

## 2027-01-01 - A registry entry's hash is written once (SEC-14)
- The database refuses any change of a registry entry except its status, and the entry goes only with its card. A trigger compares the whole row, so columns added later are covered too.
- The guards on registry entries, card metadata files and passports name `public.adc` and look nothing up in the session's own search path. A temporary table called `adc` let somebody delete a metadata file's row before. Edited in place: recreate local databases.
- Reviews: deleting an entry was left possible at first, because the mint compares hashes. That does not cover the salt, which is kept nowhere else and is needed to show later what the hash on the chain stands for. The mint now also recomputes the hash of an entry it finds, so one that is not the card's own is not minted.
- Verified with RegistryEntryIT, CardMetadataIT, PackOpenIT and PackRefundIT.
## 2027-01-01 - The API does not start as development by accident (SEC-15)
- There is no default profile any more. Without one the API stops at once and names the setting; before, it ran as development, with seed users, pretend payments and the MFA bypass.
- Development is named where it is meant: Maven's `spring-boot:run` (so `scripts/dev.ps1` and the e2e workflow work as before; only when `SPRING_PROFILES_ACTIVE` is not set) and the test settings. Starting `CollectbApplication` from an IDE needs the profile in its run configuration. The loop took the card's recommended option.
- The address guard and both sandbox guards look at the named profiles only.
- Reviews: `spring-boot:run` ignored `SPRING_PROFILES_ACTIVE` at first and ran as development, and SessionCookieTest ran its production case as development too. Both fixed. A known profile in capitals, such as `Production`, now stops the start: several checks compare the name exactly.
- Verified with NamedProfileGuardTest (starts the real application without a profile), the other guards' tests, and a start with `spring-boot:run`.

## 2027-01-01 - The application no longer owns its tables (PK-26)
- The API connects as `collectb_app`, which reads and writes rows only. `collectdb` owns the tables and is used by Liquibase alone. Before, whoever took over the API could switch off the write-once triggers. The owner agreed to the second login and sets the production password.
- Changeset 000-01 creates the login in development; elsewhere it must exist before the first start, and 000-02 says so. 000-02 also covers tables that are already there, so local databases need no reset. `DatabaseLoginGuard` refuses to start as an owner of the tables, schema or database, or as a superuser. The development passwords are defaults in the development profile only.
- Left open: an API that updates the schema itself still holds the owner's password in its settings. A deployment can run Liquibase as a separate step instead. The application's login may delete a card outside a pack, and its passport and registry entry with it; PK-27 takes that right away.
- The tests run with the same two logins (`OwnerJdbc` for what only the owner may do). Verified with the full backend suite and DatabaseLoginIT.

## 2027-01-01 - A minted pack card's serial number is confirmed (A-16)

- The serial of a card from a pack stayed `RESERVED` after the card was issued, although D-01 says `CONFIRMED`. `PackMintService` now confirms it in the transaction that issues the card. No harm was known: a refund retires both states.
- An open edition has a counter and no row per serial, so nothing is confirmed there.
- Verified: `PackOpenIT` and `PackRefundIT`, 55 run, 0 failed.

## 2027-01-01 - The steps of minting a card are shared (A-17)

- Direct issuance (A-12) mints a single card the way a pack mints many. What both need now exists once: `CardProofService` (salt, registry entry, first passport, and reading their hashes back), `CardCancellation` (taking a card back), `CardMetadataService.ensureCardGenerated`, and `CardMintGateway` in platform-api (wallet, submit, outcome). The gateway holds the rule for when a card may be called failed: only when no token can appear any more.
- No behaviour changes. One log line on a key conflict now names the key instead of the pack and attempt, which the key contains.
- Verified: the pack mint, refund, burn, transfer, gift, metadata, passport, registry and chain reconciliation suites, 140 run, 0 failed, with no test changed.

## 2027-01-02 - A brand can issue one card directly to a collector (A-12)

- `IssuanceCommandService` issues, retries and cancels; `IssuanceOrchestrator` mints through custody and the chain and settles the card. Table `issuance_mint` (036). Development only, and with no endpoint or screen yet (A-13, A-15).
- The card is issued only when the chain has confirmed the token, and failed only when no token can appear any more. Retry is the brand's decision; cancel frees the serial. A card from a pack is "not found" to both.
- Five events through the outbox and three audit actions, which the audit log page can filter by.
- Accepted by the owner: an accepted issue is finished although the brand was suspended since; a template may be used for packs and direct issue, which share its serials.
- Found in the security review and fixed: direct issue now takes the highest free serial and packs the lowest, because a gap would have told the brand what a sealed pack drew (PK-04). `edition_counter` got `taken_from_top`. Each command names the brand, and another brand's template or card is "not found". Left over, rated low: near the end of an edition "sold out" still shows that a pack took a template, so A-13 must show no remaining count and limit issues and cancels.
- Verified: `DirectIssuanceIT` (29 tests). The audit log guide names the new entries.
