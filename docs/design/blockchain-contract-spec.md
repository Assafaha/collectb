# On-chain contract and anchor specification (B-06)

**Status: the owner accepted the six decisions of §13 on 2026-12-20. The owner's review of the whole spec is still required before any deployment task.**
The interfaces are in [contracts/ICollectb.sol](contracts/ICollectb.sol). They have not been compiled, and nothing is deployed.
Builds on D-03, D-04, D-05, PK-04, PK-34 to PK-34c and CAT-09 in [mvp-architecture-validation.md](mvp-architecture-validation.md).

## 1. Scope

Two contracts on Polygon Amoy: `ICollectbCard` (ERC-721, one token per ADC) and `ICollectbRegistry` (passport checkpoints).
The chain is proof, not the product. The off-chain ledger stays the authority on ownership, except for a released card
(§4), whose owner the chain decides.

## 2. What is on chain

| Where | Data |
|---|---|
| Storage | Token id, owner, released mark per token, `adcRef` to token id, issuance and initial passport hashes, URI and metadata hash (after reveal), per request a content digest and block number, pause flag, role grants, checkpoint root, leaf count and block |
| Events only | Salt, request ids of batches and releases, mint, transfer, release and burn history |
| Call data | Everything sent is public from the moment it is broadcast, even if the transaction then fails |
| Never | Names, emails, collector, brand-user or order ids, KYC data, prices, pack id in clear, custody references, keys, passport content, images |
| Never while sealed | Template, rarity, serial, salt, real URI, metadata hash |

- Wallet addresses are public and pseudonymous; the cards of one wallet can be linked to each other. A release also
  publicly links the collector's own wallet to their platform wallet and its cards; tell the collector before they withdraw.
- A request id is the hash of a key that contains a random UUID.
- Batch items must be ordered by random ADC id, never by draw slot, or the token order would reveal the slot and its rarity
  odds. `PackMintService` does this (PK-34h).

## 3. Roles and keys

| Role | Holder | May |
|---|---|---|
| `DEFAULT_ADMIN_ROLE` | Offline multisig | Grant and revoke roles, unpause. Holds no operating role. |
| Minter, transfer, burner, revealer | Operator key in a KMS or HSM | Run the operations |
| `RELEASER_ROLE` | A separate key, **not granted at deployment** (no self-custody for now, D-14) | Release cards |
| `CHECKPOINTER_ROLE` | A separate key | Anchor checkpoints |
| `PAUSER_ROLE` | Operations | Pause |

No key is ever in the repository, a configuration file or the database. On Amoy only, development may use a test key from a
secret environment variable; the adapter refuses that under `prod`/`production`.

**Limit, stated plainly:** a compromised operator key can move or burn any token. The response is to pause, revoke the role,
grant a new key and reconcile. A release cannot be undone: a stolen releaser key can release any revealed card held by any
wallet to an address of its choice. The on-chain remedy is `transferBatch` on released cards, which the
platform keeps (§4).

## 4. Upgrade, pause, freeze

- No royalties (owner decision, D-14, 2026-12-26): the card contract does not provide ERC-2981.
- No proxy. A fix is a new deployment. A token reference already carries the contract address, so old tokens stay valid.
- Pause stops mint, transfer (holder transfers of released cards too), release, burn, reveal and anchor. Reads keep working.
- The metadata freeze is structural: one reveal and no setter.
- No per-token freeze or recovery on chain. `FROZEN` is enforced off chain (the platform is the only mover of an
  unreleased card) and recovery is a platform transfer. A released card cannot be treated as frozen, wherever it is.
- **Release is per card (D-14).** Until a token is released, `approve`, `transferFrom` and `safeTransferFrom` on it revert
  with `NotReleased`, whoever calls and whatever approval exists. `setApprovalForAll` is allowed, because it moves nothing
  by itself; custody wallets never sign an approval, since it would apply to released cards that return to them. Platform
  moves use the internal transfer; mints use the internal mint, with no receiver callback.
- `release` marks a revealed card and moves it to the collector's wallet in one transaction. A sealed card cannot be
  released. The mark is permanent, also if the card later returns to a platform wallet. There is no switch that releases
  all cards.
- `release` rejects a `to` that is zero, equal to `from` or the contract itself. It writes the mark first and then makes a
  safe transfer, so a contract wallet that cannot receive the card makes the whole call revert.
- No self-custody for now (D-14, 2026-12-26). Enabling it later is a multisig grant of `RELEASER_ROLE` plus the off-chain work
  in §11, with no new deployment. The contract itself cannot change, so what it must do with released cards is fixed at
  deployment.
- `transferBatch` and `burnBatch` still work on a released card, so the operator keeps the power to move or burn it
  (owner decision, D-14, 2026-12-26). The platform uses it only for exceptions such as theft, fraud or a court order, with two
  people approving each use. The contract does not enforce that; the off-chain flow must.

## 5. Idempotency and retry

- The request id is checked first, then the business rules. A reverted transaction stores nothing.
- Digest: `keccak256(abi.encode(<function selector>, <all arguments after requestId>))`. One namespace per contract.
- Same id and digest: `RequestAlreadyApplied`. **This is success, never a refusal:** the adapter reads
  `request(id).blockNumber`, finds the batch event and reports that result. Same id, other digest: `RequestIdConflict`.
- A late first transaction cannot apply twice: mint is guarded by `adcRef`, transfer by `from`, reveal and release by once
  per token, anchor by `sequence`.

## 6. Batch size

`MAX_BATCH` is 100 for every batch call. The port and sandbox allow 500, which one real transaction cannot hold. The real
adapter refuses above 100 before broadcasting, and startup fails if `collectb.pack.max-size` (default 50) is above 100.
There is no chunking: it would break the all-or-nothing transfer and burn. B-08 measures the gas for 100 mints and reveals.

## 7. Reveal

- Every mint leaves the token on the one generic placeholder URI. Direct issuance mints and then reveals, so there is one path.
- The reveal is submitted only after the ledger commits the pack as opened (for unsealed issuance, after the mint is
  confirmed). The collector does not wait for the chain.
- The metadata file (CAT-09) carries `adcId`, `brandId`, `templateId`, `serial` and the hash version. The salt is in the
  `CardRevealed` event, not in the file. With both, anyone can recompute the issuance hash. The file hash does not depend
  on the salt and is anchored as `metadataHash`.
- The URI holds at least 128 random bits, is not derived from the ADC id, token id or serial, cannot be listed, and is
  served only once the pack is opened.
- The URL is permanent on chain, so it uses a dedicated, stable host name (continuity, D-10). CAT-09 serves each file at
  `/api/v1/card-metadata/{token}` (the token is 43 URL-safe characters from 32 random bytes); the host name maps to that
  route, so the base URL is `https://<metadata host>/api/v1/card-metadata/` plus the token. Every case that is not public
  is one identical 404.
- The contract emits ERC-4906 `MetadataUpdate`. A failed reveal is retried under a new key; its call data is already
  public, which is acceptable because the pack is open.

## 8. Checkpoints (B-09)

- One leaf per passport version not yet anchored, hashed twice as in the interface, with sorted-pair hashing (compatible
  with OpenZeppelin `StandardMerkleTree`).
- The leaf set and sequence number are stored before sending. An empty batch is never anchored.
- A version counts as proven only once its checkpoint is confirmed.
- Snapshots hold no personal data. They cover the card only through the salted issuance hash, so that no
  hash reveals a sealed template (§11).

## 9. Port operations

| Port | Contract |
|---|---|
| `submitMint`, `submitMintBatch` | `mintBatch` (a single mint is a batch of one) |
| `findMint`, `findMintBatch` | Adapter record, then receipt; `request` and `tokenOfAdc` for recovery |
| `fenceMintKey`, `isMintKeyFenced` | Platform database only, nothing is broadcast |
| `submitTransfer`, `findTransfer` | `transferBatch` |
| `submitBurn`, `findBurn` | `burnBatch` |
| `observedEvents` | ERC-721 `Transfer` logs: from zero is a mint, to zero a burn, otherwise a transfer |
| New `submitReveal`, `findReveal` | `revealBatch` |
| New `submitCheckpoint`, `findCheckpoint` | `anchor` |
| New `submitRelease`, `findRelease` (only if D-14 offers withdrawal) | `release` |

The port trusts its caller, as today: callers authorize the ADC, wallet and hashes and derive keys on the server. Roles on
chain only protect against other chain accounts.

## 10. Failures

| Situation | Port result |
|---|---|
| RPC timeout, no answer, paused, missing role, no gas funds | Unavailable: retry with the same key, without using up a mint attempt |
| Business revert found by simulation, nothing ever broadcast for the key | Definitive refusal |
| Mined revert because of pause or a missing role | Unavailable: send the same request again in a new transaction, without using up a mint attempt. The request id stops it applying twice. |
| Mined revert with `RequestAlreadyApplied` | The applied result (§5) |
| Any other mined revert | `FAILED`, contract error |
| Nonce used up by a confirmed cancellation | `FAILED`, expired |
| Broadcast, still pending | `SUBMITTED`, never empty |
| Removed by a reorganisation | `REVERTED` |

## 11. Obligations on later tasks

**B-08 (Web3j adapter)**
- Store request key, nonce, signed bytes and every transaction hash before the first broadcast. Rebroadcast the same bytes;
  a fee bump reuses the nonce. No library retry that takes a new nonce; the one new-nonce resend is after a mined pause or
  role revert (§10).
- Allocate nonces per signer under a database lock, so two instances are safe.
- Report `FAILED` only when it is durable: the nonce is used and nothing was applied.
- Return the mined transaction hash and the `Transfer` log's own log index, which reconciliation compares.
- `CONFIRMED` needs at least N confirmations and a block at or below `finalized`. A confirmed view is never demoted.
- Event cursor: block and log index, at most 200 characters, with a rescan window.
- Disabled by default, no keys in the repository, with manual test instructions. Needs a changeset for the signed
  transactions.

**Before any real chain: batch order**
- Done (PK-34h): `PackMintService` submits a pack ordered by random ADC id, not by draw position, and `PackOpenIT` checks that
  the order does not follow the slots.

**A-10 (passport snapshots)**
- Built. The initial passport hash is immutable from mint; the snapshot covers the card only through the salted issuance
  hash and names neither template nor serial.

**B-07 (issuance)**
- Not `ISSUED` before `CONFIRMED`. Keep the same salt and hashes across retries. Use only an active wallet and apply the
  mint re-send policy. Reveal after confirmation (CAT-09 is built: the file exists before the mint).

**B-09 (checkpoints)**
- Depends on A-10. Store checkpoints, leaves and proofs. Keep exactly one checkpoint open at a time, so there are no gaps.

**Withdrawal to a collector's own wallet (only if D-14 offers it; nothing calls `release` before that)**
- Who may withdraw and when (refund window, collector status, eligibility) is checked off chain before `release`, with a
  fresh second factor and proof that the collector controls the destination address.
- While a release is pending the card is reserved: no refund, in-app transfer or second withdrawal. The checks are
  repeated before any resend (§10).
- A released card's owner is read from the chain. Reconciliation matches the release's own `Transfer` log to the release
  record, and records later transfers as ownership history, instead
  of flagging `UNEXPECTED_TRANSFER`; vault, passport, exports, refund and in-app transfer follow.

**Sealed-pack reveal (needs its own card)**
- Triggered by `pack.opened`, key `pack-reveal:{packId}:{attempt}`, retried without end with a stuck alert. CAT-09 is built.

## 12. Tests required before any deployment

Replay and conflict for every call; all-or-nothing with one bad item; burn including an already burned token; holder
transfer and approval reverts for an unreleased card, also with an operator approval; release of a sealed card, a
second release and a bad or non-receiving `to` revert; no reentrancy through the receiver callback; a released card can be moved by its holder; double reveal; pause and role denial; the adapter classifying a mined pause revert and a
duplicate request correctly; sealed token order independent of draw position; checkpoint proof vectors matching the Java code; gas
at 100 items; independent security review before mainnet.

## 13. Decisions (accepted by the owner, 2026-12-20)

The interfaces already assume the recommendation in each row. All six were accepted on 2026-12-20; row 2 changed since.

| # | Question | Decision |
|---|---|---|
| 1 | Upgradeable contract? | No: redeploy if needed. A proxy's upgrade key could rewrite the proof. |
| 2 | Holder transfers later? | Blocked, and released one card at a time by the operator. This replaces the one-way switch for all cards accepted on 2026-12-20 (owner request, 2026-12-26). A released card leaves off-chain `FROZEN`; offering withdrawal still needs D-14 and the D-05 legal review. |
| 3 | Burn a pack in which one token is already burned? | Skip it and burn the rest. |
| 4 | Also anchor the metadata file hash at reveal? (PK-04 already publishes the salt then.) | Yes. This goes slightly beyond D-04. |
| 5 | Batch limit on chain? | 100. |
| 6 | Who holds the admin key? (needed before deployment, not for this spec) | A 2-of-3 multisig, with the operator key in a KMS. |

Alternatives set aside: mint hashes in events only (cheaper, but reading them needs log history); ERC-1155 or ERC-721A
(cheaper batches, but not the decided ERC-721); passing the URI at mint (saves a transaction, adds a second code path).
