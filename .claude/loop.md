# Collectb loop: work the board and merge

This file is what a bare `/loop` runs in this project. Running it is the owner's standing request to commit,
push, open pull requests **and merge them** under the rules below, without asking. It is the "user asks" that
CLAUDE.md requires for push, PR and merge. Everything else in CLAUDE.md still applies.

**Current epic: E13 (packs and primary purchase).** Edit this line to point the loop elsewhere.

## Each iteration

1. Finish anything already in flight first: an open PR of this loop, a failing check, a merge conflict, a card
   left `in_progress` by this session.
2. Otherwise take the next ready card of the current epic in status `todo`, in board order (`exec_order`). Never
   take a card from `backlog`, and never one that another session is working on.
3. Branch from the updated `origin/master`. Follow the CLAUDE.md workflow: plan, implement, test, code review,
   security review where it applies, `description.md`, one commit per card, board updates.
4. Push and open a PR. When it is ready, merge it (see below), set the card `done` with `merge_commit_sha`, and
   continue with the next card.

## Merge rules

Merge only when all of these hold:

- every CI check has finished and passed, and GitHub reports the PR mergeable;
- the reviews found nothing above low severity, or what they found is fixed and re-tested;
- there is no unanswered review comment from a person;
- the merge is pinned to the reviewed commit (`gh pr merge --match-head-commit <sha>`).

Never merge a change that weakens authentication, authorization, brand scoping, MFA or audit, even if every check
passes. Leave the PR open, say why on the card, and go on. Never force-push, rebase a pushed branch, or skip a hook
or check. On a conflict, merge `master` into the branch.

## Do not stop to ask

- Where a card needs a product or design decision and has a recommended option, take it, and record it in the
  design doc, the PR description and a card message, saying the loop chose it.
- Where something is blocked, set the card `blocked` with the question in a card message, skip it and every card
  that depends on it, and continue. This covers: legal or compliance questions, anything about real money or a
  real provider, deleting data (including resetting a local database), weakening security, new accounts or
  secrets, and a decision with no recommended option.

## When to stop

Stop the loop (schedule no further wakeup) after **3 merged PRs**, or when no card is ready, or after two cards in
a row end up blocked. End with one summary: what merged (with links), the decisions taken on the owner's behalf,
what is blocked and the question for each, and anything not verified.
