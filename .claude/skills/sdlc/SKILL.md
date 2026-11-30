---
name: sdlc
description: Run the Collectb software development lifecycle for a feature, fix or roadmap item - plan with the architect, implement, verify with test-runner, review with code-reviewer and security, then log. Use when the user says /sdlc or asks to take a work item end to end.
---

# Collectb SDLC workflow

Input: the work item (feature, bug, roadmap phase). If none is given, ask which item to run.
Follow the stages in order. Do not skip a stage; state explicitly if one is not applicable and why.

## 1. Scope and plan
- Read the relevant parts of `docs/design/mvp-architecture-validation.md` (backlog P0-P7, open decisions) and grep `description.md` by topic.
- If the item depends on an open product decision (pack composition, transfer policy, custody cardinality, on-chain anchor, etc.), STOP and ask the user. Never assume.
- For anything non-trivial: enter plan mode and consult the **architect** subagent for boundaries, state machines and idempotency/concurrency design. Get plan approval before editing code.
- Write a short task list: one step per vertical slice (schema -> service -> API -> tests -> portal).

## 2. Implement (main session)
- Keep module ownership: no cross-module repositories/entities; use ports + adapters in `collectb-platform-api`.
- Schema changes: pre-release rule (see CLAUDE.md): edit the existing changesets and seed data in place and consolidate, with no migration or backfill changesets, until the platform goes public. Keep `db.changelog-master.xml` in sync and recreate local databases afterwards (`docker compose down -v`).
- Prefer neighbouring patterns. DTOs are records in `web/`. Do not weaken MFA, scope or independent-review rules.
- Add tests alongside: ITs in `collectb-platform-api/src/test`, including rejection paths and cross-brand/scope regressions.

## 3. Verify
- Delegate to the **test-runner** subagent: targeted ITs for touched behaviour (`-Dtest=... -Dsurefire.failIfNoSpecifiedTests=false`), then the full backend suite before finishing.
- Portal changes: `npx ng test --watch=false` and `npm run build` in `collectb-admin-portal/`.
- On failure: fix the root cause and re-run. Never report green without a run.

## 4. Review
- **code-reviewer** subagent on the diff (always).
- **security** subagent additionally if the change touches auth, OAuth2/JWT, scope, roles/assignments, Catalog approval/MFA, or issuance/ownership.
- Fix confirmed findings, re-run affected tests, and summarise any findings deliberately not fixed.

## 5. Document
- Append to the bottom of `description.md`: `## YYYY-MM-DD - <short title>` plus 2-4 bullets (what changed and why, decisions, how verified).
- Update `docs/design/mvp-architecture-validation.md` (backlog status / current gaps) if design or boundaries changed.

## 6. Hand off
- Show the diff summary and verification results. Do NOT commit, push or open a PR unless the user asks; if asked, branch off `master` first and use `/ship`.
- Close with: what is done, what is not verified, and the next roadmap item.
