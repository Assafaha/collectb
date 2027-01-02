# Collectb — Platform Design & Technology Stack

> **Main design document.** This restructured edition replaces the earlier flat version, which is kept unchanged as [platform-design-and-tech-stack-old.md](platform-design-and-tech-stack-old.md) and `Collectable Platform Design & Tech Stack (old).docx`. All technical content is preserved; it is regrouped so a reader can go from *what and why* → *domain* → *services* → *flows* → *access control* → *technology* → *continuity* → *delivery*. Conversational leftovers were removed, the field-level domain tables that the earlier Markdown conversion dropped were restored, and inconsistencies found while reorganizing are listed in [Appendix C](#appendix-c-editorial-notes-and-open-inconsistencies) rather than silently resolved.
>
> **Status:** design reference, not an implementation status report. For what is built, what is decided, and the current backlog, see [mvp-architecture-validation.md](mvp-architecture-validation.md). Where this document and the code disagree, the code reflects later decisions.
>
> **Last brought up to date: 2027-01-02.** §1.5 lists what was decided after the original design; where an older section reads differently, §1.5 and the decision records in [mvp-architecture-validation.md](mvp-architecture-validation.md) win. The Word copy of this document was not updated.

## Contents

1. [Vision and scope](#1-vision-and-scope)
2. [Domain model](#2-domain-model)
3. [Services and module boundaries](#3-services-and-module-boundaries)
4. [Core flows](#4-core-flows)
5. [Identity and access control](#5-identity-and-access-control)
6. [Technology stack](#6-technology-stack)
7. [Platform continuity and asset portability](#7-platform-continuity-and-asset-portability)
8. [Delivery: MVP capabilities and next artifacts](#8-delivery-mvp-capabilities-and-next-artifacts)
- [Appendix A: Worked example with mocked data](#appendix-a-worked-example-with-mocked-data)
- [Appendix B: FAQ](#appendix-b-faq)
- [Appendix C: Editorial notes and open inconsistencies](#appendix-c-editorial-notes-and-open-inconsistencies)

## 1. Vision and scope

### 1.1 Executive summary

This document defines the technical design for an Authenticated Digital Collectibles platform that enables brands to create, issue, manage, and distribute official digital collectibles while preserving authenticity, scarcity, ownership, and provenance. The platform is designed so collectors interact with familiar product concepts such as ADCs, Vaults, Digital Passports, and Registries, while blockchain, wallets, and custody remain implementation details behind the experience.

The selected architecture is a modular platform with strong bounded contexts rather than a large set of independent microservices from day one. The MVP (Minimal Viable Product) will start with a Platform API that contains the main business modules and will separate infrastructure-oriented capabilities such as blockchain, custody, notification, and audit processing only where operationally justified. This approach reduces initial delivery complexity while preserving a clear path to extract services later based on scale, security, or ownership needs.

The core technology stack uses Next.js/React for the visually rich collector web experience, Angular for brand and administrative portals, Flutter for mobile applications, Java 21 and Spring Boot for backend implementation, PostgreSQL/Aurora for transactional data, Redis for caching, OpenSearch for discovery, Amazon S3 and CloudFront for media storage and delivery, Kafka for event streaming, Polygon and ERC-721 for blockchain proof, Fireblocks for custodial wallet management, and Kubernetes-based deployment on AWS.

The primary domain concept is the ADC or Authenticated Digital Collectible. A Collection represents a brand-managed release or set. A Collectible Template defines what can be issued; and an ADC is the specific issued asset owned by a collector. Each ADC is linked to a Digital Passport, Registry Entry, Ownership Record, Custodial Wallet, and optional Blockchain Token that provides cryptographic proof.

For the MVP, collectors will not hold private keys directly. The platform will provide custodial ownership through a custody provider such as Fireblocks, while maintaining an internal ownership ledger and reconciling that state against blockchain events. The system should support a future self-custody option without requiring it in the first release.

The first MVP focuses on the core flow: a brand creates a collection, defines collectible templates, issues ADCs, assigns them to collector custodial accounts, registers blockchain proof, and enables collectors to verify authenticity, ownership, and provenance. Marketplace, auctions, advanced trading, AI recommendations, multi-chain support, and advanced fraud detection are intentionally deferred until the core issuance and verification model is proven. Since 2026-12-05 the scope also includes **primary pack sales** (§1.5, §4.3).

### 1.2 MVP scope and non-goals

MVP means Minimum Viable Product. For this platform, the MVP should be the smallest version that proves the core product idea: a licensed brand can create a digital collectible collection, issue blockchain-backed Authenticated Digital Collectibles (ADCs), assign them to custodial collector accounts, and allow collectors to verify authenticity, ownership, and provenance without needing to understand blockchain technology.

The first MVP will not include a full marketplace, auctions, complex trading, AI recommendations, multi-chain support, or advanced fraud detection. These capabilities are intentionally deferred until the core ADC issuance, custody, ownership, verification, and registry flows are proven.

**Exception (decided 2026-12-05):** primary pack sales are in the MVP. A collector buys a sealed pack from a brand; the cards are created and minted only after the payment is confirmed, and a sealed pack can be transferred. Resale, listings and trading stay deferred.

**Exception (decided 2026-12-27):** a collector can send one card to another collector for free. **Also decided 2026-12-27, with test payments only:** a collector can bid for a single card that others own (built, see §4.5). The design, and the legal and payment questions that keep bids off in production, are in [collector-trading.md](collector-trading.md). Listings, auctions and swaps stay deferred.

**Community (requested by the owner, 2026-12-27), partly built, off in production:** a chat room for each brand, open to signed-in collectors; posting from age 13. Reading, posting, reporting and blocking work, and moderation has its API (CM-01 to CM-06); the moderators' screens are still to come and are needed first. See [community-chat.md](community-chat.md).

### 1.3 Architecture style and core decisions

The platform will be implemented as a modular platform, not as a large set of independent microservices from day one. The system is divided into clear bounded contexts: identity, brand management, catalog, ADC lifecycle, ownership, custody, blockchain registry, marketplace, trading, notification, and audit. This structure keeps the first implementation manageable while preserving a clean path to extract high-scale or operationally complex modules into independent services later.

For the first version, the selected implementation model is a modular monolith with strong internal boundaries, supported by a small number of separately deployable technical services where separation is operationally justified. The initial deployment will group the business modules inside the Platform API and separate infrastructure-oriented capabilities such as Blockchain/Custody integration and Notification/Audit processing when needed. This reduces operational complexity while still supporting future scalability.

| Design Decision | Conclusion |
|---|---|
| Architecture style | Use a modular platform with strong bounded contexts rather than many independent microservices in the first release. |
| MVP deployment model | Start with a Platform API that contains the main business modules, plus separate workers or services for blockchain/custody operations and notification/audit processing where needed. |
| Service extraction strategy | Extract modules into independent services only when scale, security, operational isolation, or delivery ownership justifies the added complexity. |
| Domain ownership | Keep service boundaries aligned with the domain model: Brand, Catalog, ADC, Collector, Custody, Blockchain, Marketplace, Trading, Notification, and Audit. |
| Blockchain role | Use blockchain as the verification and proof layer, while keeping user experience, catalog, media, trading logic, custody policy, and recovery workflows off-chain. |

### 1.4 Design principles (consolidated)

These principles recur throughout the source and are collected here so they can be checked against any change.

| # | Principle | Where it is detailed |
|---|---|---|
| 1 | **Blockchain is proof, not the product.** Keep ownership/provenance proof on-chain; keep content, trading logic, accounts, governance, and recovery off-chain. | §2.4, §2.6 |
| 2 | **The ADC is the business asset.** Collections and templates are product definitions; a collector owns ADCs, never templates; the token is the proof object. | §2.1 |
| 3 | **Collector and ADC stay separate.** Collector owns the person/account and eligibility; ADC owns the issued asset and its lifecycle. | §2.3 |
| 4 | **Modular platform first.** Strong bounded contexts inside one Platform API; extract services only when scale, security, isolation, or ownership justifies it. | §1.3, §3 |
| 5 | **Each service owns its data.** No overlapping data responsibility; read models (history, vault, marketplace views) are never the source of truth. | §2.9, §3 |
| 6 | **Passport changes are append-only.** Current passport is mutable only through new immutable versions. | §2.5 |
| 7 | **Issuance is idempotent and asynchronous.** Persist intent, mark pending, reconcile against the chain, and never report success on provider acceptance alone. | §4.1 |
| 8 | **Custodial first, self-custody later.** Collectors do not hold keys in the MVP; the design must not preclude self-custody. | §1.1, §7 |
| 9 | **Scope is separate from permission.** Brand users act only inside assigned brand scope; privileged actions need step-up authentication and audit. | §5 |
| 10 | **The platform must survive its operator.** Ownership, verification, and exports remain available if the company fails. | §7 |

### 1.5 Decisions since this design

| Decision | What was decided |
|---|---|
| Pack sales (PK-01 to PK-06, PK-24) | A pack draws all its cards from one collection set, with a fixed card count and published rarity odds per slot. USD, United States first, platform is seller of record. Refunds only for a sealed pack still held by its buyer. Production payments wait for legal sign-off. |
| Edition serials (D-01) | A limited-edition serial is reserved, then confirmed; a confirmed serial is never reused. |
| ADC states (D-02) | `issuance_status`, `mint_status` and `asset_status` are separate fields. |
| Providers (D-03) | Sandbox custody and chain adapters only; they are refused in production. Final means at least N confirmations. A real chain adapter on Polygon Amoy comes before any public launch; the custody provider is not chosen (Fireblocks below is a candidate). |
| On-chain anchoring (D-04) | Issuance hash and initial passport hash at mint; later passport versions by periodic Merkle checkpoints. SHA-256 over canonical JSON. No personal data. Passports and their versions are built (A-10, 2026-12-31): made when a card is minted, revoked by a refund, kept in the database and not yet shown anywhere. The registry entry with the issuance hash and its salt is written once too; only its status changes (SEC-14). |
| Wallets and transfers (D-05) | One platform-managed wallet per collector for now; transfers only between platform wallets. For a sealed pack, and since 2026-12-27 for a single card, the ledger moves first and the chain follows. |
| Who may issue (D-06) | A privileged brand-scoped role, `BRAND_ISSUER` (§5.4). |
| Direct issuance (A-12) | A brand can issue one card to a collector without a pack (2027-01-02, §4.1). Built as a service and a job; the endpoints and the screen are not. What was accepted is finished even if the brand is suspended afterwards. A template may be used for both packs and direct issue; they share its serials, and direct issue takes the highest free one and packs the lowest, so a gap does not tell a brand what a sealed pack drew. Near the end of an edition "sold out" still can. |
| Brand applications (D-08) | Deferred (2026-12-30). A Platform Admin creates each brand after an agreement made outside the platform; "For brands" on the public site is an information and contact page. Suspending, reinstating and revoking a brand stay in scope. |
| Continuity (D-10) | Exports first (2026-12-30): collector and brand exports, a read-only verification mode, public verification and a runbook are built; escrow, successor operator and step-in rights stay contractual (§7). None of it is built yet. |
| Audit events (D-11) | An append-only audit table in its own module, written with the change it records and not through the outbox, because it holds an IP address (2026-12-30). Never passwords, tokens, names or e-mail addresses. Built (2026-12-31): the table, its writer, the identity events, brand and template decisions, and an API and an admin portal page for platform administrators to read the log (E-03 to E-05, E-10, E-11). The permission for it, and every `PLATFORM_` permission, can only be given to a role of type PLATFORM (SEC-08). The other permissions that act on all brands or collectors, such as refunds and suspending a collector, cannot be given to a role of a brand or a collector (SEC-11). |
| Sign-in limit (SEC-03) | After 5 wrong passwords in a row an account takes no password for 1 minute, growing to at most 15; the answer is the same whether the account exists or not (2026-12-31). Browsers the account signed in with before are counted apart, so a guesser cannot keep the owner out there (SEC-05). Registration is limited to 30 attempts an hour per public address (SEC-10). A limit per address works once the deployment names its proxies in `collectb.web.trusted-proxies` (SEC-06, built, empty by default). |
| Database logins (PK-26) | The running application connects as `collectb_app`, which only reads and writes rows. The login that owns the tables is used by Liquibase alone. The application does not start as an owner or superuser (2027-01-01, §5.3). |
| Public addresses and profile (SEC-12, SEC-13, SEC-15) | The API does not start until its profile is named; nothing runs as development by default. Outside development the API does not start unless its own addresses and the origins of both portals are set and public https, or when a portal is stored with other addresses than the settings name; a sign-in returns only to those origins. Nothing stored is corrected by itself (§5.3). |
| Events (D-07) | Postgres transactional outbox, at-least-once delivery; Kafka later behind the same contracts. |
| Second factor (D-09) | Authenticator app first, passkeys to follow; a step-up lasts 10 minutes (§5.3). |
| Tokens of a refund (PK-05, PK-34c) | The refund completes first; the tokens are then burned, retried until the chain confirms, with an alert when a burn is stuck. |
| Contract interface (B-06) | [blockchain-contract-spec.md](blockchain-contract-spec.md): a non-upgradeable ERC-721 card contract and a separate checkpoint registry; batches of at most 100; a burn skips an already burned token; the reveal also anchors the metadata file hash; the admin key is a 2-of-3 multisig (accepted 2026-12-20). Nothing is compiled or deployed, and the whole spec still needs the owner’s review before deployment. Holder transfers are blocked and can be released one card at a time (2026-12-26). No self-custody for now (D-14, 2026-12-26): the release role is not granted at deployment; it may be enabled later. The platform keeps the power to move or burn a released card, for exceptions only, with two approvals. The contract has no royalties. |
| Card metadata (CAT-09) | Built (2026-12-21). The platform generates one ERC-721 style metadata file per card from its approved template when the card is issued, with its serial number. Brands no longer supply a metadata URI. The file is public over HTTPS once the card is revealed, holds no personal data and cannot be found while the pack is sealed. Hash as in D-04. A card is not minted until its file exists. Served at `/api/v1/card-metadata/{token}`; the same 404 for anything not yet public. |
| Sending a single card (TR-01 to TR-07) | Decided by the owner and built (2026-12-27): free, to a collector code, and the recipient must accept. Ownership moves first and the chain follows. Cards from a new pack may be sent at once. The recipient needs only an active account. |
| Bidding for single cards | Decided and built (2026-12-27), test payments only; the switch is refused outside development: [collector-trading.md](collector-trading.md). The platform and the brand earn nothing; the payment provider's charge is taken from the seller at cost and shown first. No waiting time to sell or to withdraw. Sellers pass the same age and place checks as buyers. Who is the seller on the receipt, and tax, are questions for the lawyer (PK-06). |
| Community chat (CM-00) | Decided 2026-12-27; nickname, rooms, reading, posting, reporting with automatic hiding, blocking and the moderation API built (CM-01 to CM-06), the screens for moderators and appeals not. One text room per active brand. Any signed-in collector reads; posting needs age 13 or over and a unique public nickname, never the display name. The brand's admins moderate its own room and the platform every room; the platform can undo what a brand decided, threat and child-safety reports go to the platform only, and the person concerned can ask it to look again. Off in production until the screens are built and the legal review is done. Design and all choices: [community-chat.md](community-chat.md). |

## 2. Domain model

### 2.1 Terminology and product hierarchy

The terms Collection, Collectible Template, Collectible, and ADC must be used consistently because they describe different levels of the product hierarchy. A Collection is a brand-managed release or set. A Collectible Template is the blueprint for a collectible type inside that collection. An ADC is a specific issued authenticated digital collectible created from a template and assigned to a collector.

| Term | Meaning | Example | Owned By |
|---|---|---|---|
| Brand | The company or IP owner that controls the product identity, artwork, release strategy, and governance rules. | Pokémon, One Piece, Marvel, NBA | Brand domain |
| Collection | A brand-managed grouping of collectibles, usually representing a release, series, season, drop, set, or campaign. | Pokémon 151, One Piece Genesis Set, Marvel Heroes Series 1 | Catalog Service |
| Collectible Template | The definition or blueprint of a collectible type that can be issued as one or more ADCs. | Charizard Holographic, Luffy Legendary Card, Spider-Man Rare Variant | Catalog Service |
| ADC | A specific issued Authenticated Digital Collectible created from a template. This is the asset that can be assigned to a collector, verified, traded, frozen, recovered, and represented by blockchain proof. | Charizard Holographic #0042 owned by Collector A | ADC Service |
| Collectible | A generic product-language term. In technical design, it should be qualified as Collection, Collectible Template, or ADC to avoid ambiguity. | “Collectible” may refer to the general item experience, but the model should use more precise terms. | Context-dependent |

Recommended Hierarchy

Brand

└── Collection

└── Collectible Template

└── ADC

#### Examples

| Brand | Collection | Collectible Template | ADC Example |
|---|---|---|---|
| Pokémon | Pokémon 151 | Charizard Holographic | Charizard Holographic #0042 assigned to Collector A |
| One Piece | One Piece Genesis Set | Luffy Legendary Card | Luffy Legendary Card #0187 assigned to Collector B |
| Marvel | Marvel Heroes Series 1 | Spider-Man Rare Variant | Spider-Man Rare Variant #0009 assigned to Collector C |
| NBA | World Cup 2026 Legends | Legendary Player Signature Card | Legendary Player Signature Card #1024 assigned to Collector D |

In these examples, the Collection is the brand-managed release, the Collectible Template is the reusable definition inside that release, and the ADC is the unique issued asset that appears in a collector’s Vault with its own serial number, ownership record, Digital Passport, Registry Entry, custody reference, and blockchain proof.

Design rule: A collector owns ADCs, not Collections or Collectible Templates. Collections and templates are brand/catalog definitions. ADCs are the issued assets that appear in the collector’s Vault and are linked to ownership records, Digital Passports, Registry Entries, custodial wallets, and blockchain proof.

### 2.2 Domain objects (overview)

The most important design decision is to separate the product concept from the technical implementation. An Authenticated Digital Collectible (ADC) is the business object that collectors understand and own. A Collectible Template defines what can be issued. A Blockchain Token is the on-chain proof used to verify authenticity, ownership, and provenance.

- Brand: the licensed IP owner, publisher, or rights holder that controls product identity, commercial authorization, collectible governance, brand users, approval rules, and the right to create official collections on the platform.
- Collection: a brand-managed release, set, season, campaign, or product drop that groups related collectible templates under one release context, including release timing, publishing status, eligibility rules, and commercial governance.
- Collectible Template: the reusable blueprint for a collectible type before issuance. It defines the card or item identity, rarity, edition size, media asset reference, trait model, publishing status, and validation rules used before ADCs can be minted. The platform generates each card’s metadata file from it at issuance (CAT-09): brands enter no metadata URI, hash or schema version.
- Media Asset: the platform object that represents the artwork, image, video, animation, thumbnail, or other media file used by a template or passport. It stores media-specific details such as storage URI, CDN URI, asset type, content information, and checksum. It should not own metadataHash; metadata and passport hashes belong to metadata, registry, or passport version objects.
- ADC / Authenticated Digital Collectible: the specific issued asset created from an approved template. This is the business object owned by a collector and linked to serial number, lifecycle state, Digital Passport, Registry Entry, Ownership Record, Custodial Wallet, and optional Blockchain Token proof.
- Collector: the platform account that receives, owns, views, verifies, trades, or transfers ADCs. The collector owns account-level information such as profile, account status, preferences, KYC status, and eligibility state, but does not directly own blockchain key material in the MVP.
- Custodial Wallet: the blockchain wallet managed by the platform or custody provider on behalf of a collector. It holds the ERC-721 token while abstracting private-key management, recovery, provider account mapping, and wallet operational status away from mainstream collectors.
- Ownership Record: the internal ledger record that links an ADC to a collector and custodial wallet over a valid time range. It is the platform source of truth for ownership history, acquisition type, current ownership status, valid-from/valid-to periods, and transfer or recovery transitions.
- Blockchain Token: the ERC-721 on-chain proof object representing the issued ADC. It provides public proof of token identity, contract origin, owner wallet, mint transaction, and selected hash anchors, but it does not contain the full TCG data, media files, collector profile, or evolving Digital Passport content.
- Blockchain Event: a normalized off-chain record of an observed on-chain event such as mint confirmation, transfer, freeze, recovery, burn, or checkpoint anchoring. It supports reconciliation, ordering, failure recovery, audit analysis, and timeline enrichment.
- Digital Passport: the current collector-facing profile of the ADC. It exposes the latest authenticity state, current version pointer, latest snapshot URI, latest passport hash, operational status, and curated business view of the collectible.
- Digital Passport Version: an immutable snapshot of the Digital Passport at a specific point in time. Each version records its version number, snapshot, snapshot hash, change reason and timestamp. Its checkpoint is linked in a table of its own (B-09).
- Registry Entry: the official platform registration record for an ADC. It verifies that the asset belongs to an approved brand, collection, template, edition, serial number, and authenticity context, and provides the platform-side registry identity used for verification.
- Registry Checkpoint: a batch, root-hash, or checkpoint record that anchors one or more registry and passport updates. It allows the platform to prove later off-chain changes without writing every Digital Passport update directly to the blockchain.
- Marketplace Listing: a commercial listing that exposes an eligible ADC for sale or trade. It defines seller, asking price, currency, listing state, expiration policy, reservation state, and eligibility validation without becoming the ownership source of truth.
- Transaction: the business record for a purchase, sale, trade, primary issuance, transfer, or reservation workflow. It coordinates buyer, seller, ADC, listing reference, payment state, ownership transition, and settlement state.
- Settlement Record: the financial or operational settlement result for a sale, trade, transfer, or primary issuance. It captures provider references, gross amount, fee amount, net amount, currency, payment status, and final settlement timestamp.
- Rarity: a brand's own ordered list of rarities. A template picks one; a template without one is never drawn into a pack.
- Pack Definition: what a brand sells: name, price, sale window, one collection set, a card count and slots with rarity odds. Its templates are frozen at publish.
- Purchase Order: the hold that reserves exact serials while a collector pays (10 minutes by default).
- Pack: the sealed or opened pack a collector holds. Its contents are drawn at the hold, sealed with a keyed hash and hidden from everyone while sealed.
- Brand Commercial Terms: versioned per brand: hold duration, platform fee and payout schedule. Only a platform administrator edits them.
- Vault Item: the collector-facing read model that describes how an owned ADC appears inside the collector’s Vault. It includes display status, favorite flag, sort order, visibility, acquired-at timestamp, and links back to the authoritative ownership record.
- History Event: a normalized business event describing something that happened to an ADC or collector, such as issuance, assignment, sale, transfer, freeze, recovery, passport update, display event, or registry update.
- ADC Timeline: a read-optimized chronological view assembled from ownership records, transactions, blockchain events, passport versions, registry updates, marketplace activity, and audit events. It supports collector, brand, support, and compliance history views.
- Audit Event: an immutable operational and security record that captures who performed an action, what object was affected, when it happened, which service produced it, and under which correlation context.

### 2.3 Collector and ADC domain separation

The Collector Service and ADC Service should remain separate because they own different parts of the domain. The Collector Service owns the person or account side of the platform, while the ADC Service owns the issued collectible lifecycle, authenticity state, and asset state.

| Service | Primary Responsibility | Owns | Does Not Own |
|---|---|---|---|
| Collector Service | Manages the collector account, profile, eligibility, account status, KYC status, preferences, and onboarding lifecycle. | Collector identity, account status, KYC status, eligibility rules, account preferences, and collector profile. | ADC lifecycle, mint status, ownership history, blockchain token state, or custody wallet operations. |
| ADC Service | Manages the ADC lifecycle and coordinates the off-chain state of each issued authenticated digital collectible. | ADC, mint status, asset status, authenticity state, Digital Passport linkage, Registry Entry linkage, freeze state, recovery state, ownership record coordination, provenance, and blockchain token linkage. | Collector profile, collector account settings, KYC decisioning, login identity, or personal account preferences. |

In simple terms, the Collector Service answers “who is the collector and is the collector eligible?”, while the ADC Service answers “what is this ADC and what is its lifecycle state?”. During issuance, the ADC Service should call the Collector Service to validate that the target collector exists and is eligible before resolving or creating a custodial wallet.

### 2.4 Blockchain proof model

The on-chain token is not the complete TCG card data and should not be treated as the primary container for artwork, game attributes, rarity metadata, media files, or brand-specific collectible content. In this architecture, the on-chain token is the public blockchain proof object that represents one issued ADC and connects it to a verifiable ownership and authenticity layer.

The ADC remains the business asset that collectors understand. The Digital Passport and Registry Entry contain the rich collectible meaning, including the TCG identity, edition details, authenticity status, history, and metadata references. The blockchain token provides an independent proof that a specific ADC was officially minted, assigned to a wallet, and can be verified outside the platform database.
- Existence proof: the token proves that a specific ADC was issued by the official smart contract.
- Ownership proof: the token identifies the wallet that currently holds the blockchain representation of the ADC.
- Authenticity proof: the token is valid only if it was minted by the authorized platform or brand contract.
- Off-chain data anchor: the token can reference or hash the Digital Passport, Registry Entry, or metadata payload so off-chain data can be verified against a known proof.
- Independent verification: external parties can verify that the token exists, belongs to a wallet, and came from the official contract without relying only on the platform database.

Recommended on-chain or token-associated fields include contract address, token ID, chain, owner wallet address, mint transaction hash, metadata URI or registry URI, and metadata or authenticity hash. The actual TCG data, card artwork, rarity rules, edition logic, media files, collector profile, Digital Passport, Registry Entry, trading history, recovery state, and custody mapping remain off-chain under platform control.

Design rule: The on-chain token should be interpreted as the official, verifiable blockchain proof that a specific ADC exists, is authentic, and is currently assigned to a wallet. It does not need to contain the full TCG collectible data in order to provide value.

### 2.5 Digital Passport versioning model

The Digital Passport should be modeled as a mutable business concept with immutable versions. A hash does not contain the Digital Passport; it is a cryptographic fingerprint of one specific passport snapshot. Therefore, when the passport changes over time, the platform must create a new passport version with a new snapshot URI and snapshot hash.

The recommended model is to keep the current Digital Passport as the collector-facing profile, while preserving each historical version as an immutable snapshot. The blockchain token may reference the initial passport snapshot, the current passport snapshot, or a registry checkpoint hash, but it should not be treated as the full container of the evolving passport data.

| Concept | Recommended Meaning |
|---|---|
| DigitalPassport | The current collector-facing profile of the ADC, including current status, current version pointer, and latest snapshot reference. |
| DigitalPassportVersion | An immutable snapshot of the Digital Passport at a specific point in time, with its own version number, snapshot URI, snapshot hash, creation metadata, and change reason. |
| snapshotHash | A fingerprint of one immutable passport version, not the full evolving passport object. |
| registryCheckpointHash | A periodic root hash that can anchor multiple passport updates on-chain without writing every update directly to the blockchain. |

### 2.6 On-chain vs. off-chain responsibility split

| Layer | Should Contain | Should Not Contain |
|---|---|---|
| Smart Contract / On-chain token | Contract address, token ID, current owner wallet, mint transaction, immutable issuance hash, initial passport snapshot hash, metadata URI (a generic placeholder until revealed) and, after reveal, the metadata file hash. Passport checkpoints sit in a separate registry contract. | Full TCG metadata, artwork, collector identity, marketplace logic, full Digital Passport content, private custody mapping, or operational recovery workflow details. |
| BlockchainToken table | Internal reference to the on-chain token, chain, contract address, token ID, owner wallet mirror, mint transaction hash, token status, and reconciliation metadata. | Collector profile details, full passport payload, card artwork, or brand catalog payloads. |
| DigitalPassport table | Pointer to the current version, authenticity status, and passport operational status. | Historical snapshot payloads or direct blockchain state that should be reconciled by the Blockchain Service. |
| DigitalPassportVersion table | Immutable version records: snapshot, snapshot hash, change reason, creation time. | Mutable current-state fields that belong on the DigitalPassport row. |

### 2.7 Relationships and cardinalities

| Source Object | Relationship | Target Object | Cardinality | Design Meaning |
|---|---|---|---|---|
| Brand | owns | Collection | 1 → 0..* | A licensed brand may publish multiple collections over time. |
| Collection | contains | CollectibleTemplate | 1 → 1..* | A collection must define at least one template before ADCs can be issued. |
| CollectibleTemplate | produces | ADC | 1 → 0..* | A template is the blueprint; each issued ADC is a unique instance with its own serial and lifecycle. |
| ADC | has | DigitalPassport | 1 → 1 | Each issued ADC has one current collector-facing passport profile. |
| DigitalPassport | has versions | DigitalPassportVersion | 1 → 1..* | Passport evolution is append-only; every business change creates a new immutable snapshot. |
| ADC | is represented by | BlockchainToken | 1 → 0..1 | The blockchain token is optional during pending issuance but becomes the public proof object after minting. |
| ADC | has | OwnershipRecord | 1 → 1..* | Ownership is tracked as a historical ledger and not overwritten on transfer. |
| Collector | owns through ledger | OwnershipRecord | 1 → 0..* | A collector may own many ADCs over time, including previous and current ownership states. |

| Source Object | Relationship | Target Object | Cardinality | Design Meaning |
|---|---|---|---|---|
| Collector | manages | CustodialWallet | 1 → 1..* | A collector has at least one platform-managed wallet and may later have multiple wallets by chain, provider, or custody model. |
| CustodialWallet | holds | BlockchainToken | 1 → 0..* | The wallet holds on-chain tokens, while internal ownership remains governed by the ownership ledger. |
| BlockchainToken | has observed events | BlockchainEvent | 1 → 0..* | Observed on-chain events are stored separately for reconciliation and timeline enrichment. |
| ADC | has | RegistryEntry | 1 → 1 | The registry entry is the official platform/brand registration record for the issued ADC. |
| RegistryEntry | may be anchored by | RegistryCheckpoint | 1 → 0..* | Checkpoints can batch multiple registry/passport updates into verifiable root hashes. |
| MarketplaceListing | may produce | Transaction | 1 → 0..1 | A listing may expire or be cancelled without producing a transaction. |
| Transaction | may have | SettlementRecord | 1 → 0..1 | Settlement is optional because not every transaction requires payment or external financial settlement. |
| Collector | may have | VaultItem | 1 → 0..* | Vault items are presentation/read-model records and should not replace the ownership ledger. |
| Brand | owns | PackDefinition | 1 → 0..* | A pack draws all its cards from one collection set of the brand. |
| PackDefinition | is bought as | Pack | 1 → 0..* | Each purchase holds and fills one pack instance. |
| Pack | contains | ADC | 1 → 1..* | The ADCs exist from payment; the pack gates their visibility until it is opened. |

### 2.8 Lifecycle state reference

The source proposes these state progressions. They are a starting vocabulary, not a closed contract; see [Appendix C](#appendix-c-editorial-notes-and-open-inconsistencies) for how the naming conflicts were settled.

| Object | Proposed states |
|---|---|
| Collectible Template | `DRAFT` → `READY_FOR_REVIEW` → `APPROVED` → `PUBLISHED` → `RETIRED` |
| ADC | Three separate fields. `issuance_status`: `PENDING_ISSUANCE` → `ISSUED`, `ISSUANCE_FAILED` or `CANCELLED`. `mint_status`: `NOT_SUBMITTED` → `SUBMITTED` → `CONFIRMED` or `FAILED`. `asset_status`: `ACTIVE` ↔ `FROZEN` → `REVOKED` / `BURNED` |
| Blockchain Token | `PENDING` → `MINTED` → `TRANSFER_PENDING` → `TRANSFERRED` → `FROZEN` → `RECOVERED`; a refunded pack's tokens go `BURN_PENDING` → `BURNED` |
| Marketplace Listing (deferred) | `DRAFT` → `ACTIVE` → `RESERVED` → `SOLD` / `CANCELLED` / `EXPIRED` |
| Pack Definition | `DRAFT` → `READY_FOR_REVIEW` → `APPROVED` → `PUBLISHED` → `RETIRED` (or `CHANGES_REQUESTED`) |
| Purchase Order | `HELD` → `PAYMENT_PENDING` → `PAID` → `FULFILLED`; or `EXPIRED`, `FAILED`, `CANCELLED`; then `REFUND_PENDING` → `REFUNDED` |
| Pack | `HELD` → `SEALED` → `OPENED`; or `RELEASED`, `VOIDED` |
| Card offer (gift) | `OFFERED` → `ACCEPTED` / `DECLINED` / `CANCELLED` / `EXPIRED` |
| Bid | `OPEN` → `CONFIRMED` → `COMPLETED`; or `WITHDRAWN`, `EXPIRED`; back to `OPEN` when the sale fails |
| Answer to a bid | `OFFERED` → `CHOSEN`; or `WITHDRAWN`, `CLOSED` |
| Sale between collectors (trade order) | `RESERVED` → `PAYMENT_PENDING` → `PAID` → `COMPLETED`; or `EXPIRED`, `FAILED`, `CANCELLED`; then `REFUND_PENDING` → `REFUNDED` |
| Ownership Record | `ACTIVE` → `TRANSFER_PENDING` → `TRANSFERRED` → `REVOKED` / `RECOVERED` |
| Custodial Wallet | `CREATED` → `ACTIVE` → `SUSPENDED` → `RECOVERY_PENDING` → `CLOSED` |
| Brand Application / Brand | `DRAFT` → `SUBMITTED` → `UNDER_REVIEW` → `APPROVED` → `BRAND_CREATED` → `ACTIVE`; `UNDER_REVIEW` → `REJECTED`; `ACTIVE` → `SUSPENDED` → `REVOKED` |
| Issuance flow (from §4.1) | ADC `PENDING_ISSUANCE` → issued, or `ISSUANCE_FAILED` with retry/cancel |

### 2.9 Aggregate boundaries

- Brand Aggregate: Brand, brand users, permissions, licensed properties, and governance rules.
- Catalog Aggregate: Collection, collectible template, edition rules, metadata, rarity, traits, and media references.
- ADC Aggregate: ADC, Digital Passport, Digital Passport Version, Registry Entry, ownership record, ownership status, provenance, freeze state, and recovery state.
- Blockchain Aggregate: Blockchain token, contract reference, token status, mint transaction, transfer transaction, and reconciliation events.
- Custody Aggregate: Collector custody account, custodial wallet, custody provider reference, key-management policy, and recovery workflow.
- Marketplace Aggregate: Listing, offer, sale transaction, trade transaction, price, and settlement state.
- History Aggregate: History event, ADC timeline, collector activity timeline, transaction timeline, source event reference, event type, and chronological read model.
- Audit Aggregate: Audit event, actor, action type, object reference, timestamp, source system, and correlation ID.

### 2.10 Field reference

Implementation-oriented definitions for each domain object. Each table lists recommended fields and their meaning, with design notes for the unresolved structural choices (on-chain anchoring, off-chain ownership, versioning, custody, marketplace state, auditability).

#### Brand

| Field | Explanation |
|---|---|
| brandId | Internal unique identifier for the licensed brand. |
| name / brandName | Human-readable brand name used in portals, catalog displays, and governance workflows. |
| licenseStatus | Indicates whether the platform is currently authorized to create or distribute official collectibles for the brand. |
| governancePolicyId | Reference to brand rules such as approval flow, minting permissions, recovery policy, marketplace policy, and metadata change policy. |

#### Brand Onboarding and Approval Model

A Brand represents a trusted issuer within the platform and must be treated as a privileged business entity rather than a standard user account. Brands can create collections, issue Authenticated Digital Collectibles, define scarcity and governance rules, manage collector experiences, and control official digital asset ecosystems. For this reason, Brand creation must not be exposed as an unrestricted public self-service action.

The platform should support public user registration, but Brand activation should follow an approval workflow. A user may submit a Brand Application, but only a Platform Administrator may approve the application and create or activate the Brand tenant.

> **Not in the MVP (D-08, 2026-12-30).** Until the application workflow is built, a Platform Administrator creates each brand after an agreement made outside the platform. The rest of this section describes the later workflow; suspending and revoking a brand stay in scope.

##### Registration Strategy

- Collector registration is public and self-service.
- Brand registration is submitted as an application.
- Brand creation and activation require Platform Administrator approval.
- A Brand entity should be created only after the application is approved.

##### Brand Application Process

Any authenticated user may submit a Brand Application. The application should capture company name, brand name, corporate website, business email address, contact person, country of operation, brand description, licensing or ownership information, and optional supporting documentation. After submission, the application enters a review state and cannot issue collectibles until approved.

##### Platform Administration Responsibilities

- Approve Brand applications.
- Reject Brand applications.
- Request additional information from applicants.
- Suspend Brand operations when required.
- Revoke Brand authorization for legal, compliance, fraud, or governance reasons.

##### Brand Application Lifecycle

DRAFT → SUBMITTED → UNDER_REVIEW → APPROVED → BRAND_CREATED → ACTIVE

UNDER_REVIEW → REJECTED

ACTIVE → SUSPENDED → REVOKED

##### Brand Verification Status

| Value | Description |
|---|---|
| PENDING_VERIFICATION | Application submitted and awaiting review. |
| VERIFIED | Brand ownership successfully verified. |
| ACTIVE | Brand is authorized to operate and issue collectibles. |
| SUSPENDED | Brand is temporarily restricted from platform operations. |
| REVOKED | Brand authorization is permanently removed. |

##### Operational Restrictions

Only Brands with licenseStatus set to ACTIVE may create collections, publish collections, issue ADCs, register Digital Passports, mint blockchain-backed assets, configure marketplace integrations, or manage collector-facing collectible experiences.

##### Architectural Rationale

The platform intentionally separates BrandApplication from Brand. The BrandApplication captures the request, evidence, review status, and decision history. The Brand entity represents an approved issuer tenant and should exist only after successful approval. This reduces legal, trademark, fraud, and reputation risk while preserving a smooth onboarding path for legitimate brands.

#### Collection

| Field | Explanation |
|---|---|
| collectionId | Unique identifier for the brand release, set, season, campaign, or product drop. |
| brandId | Reference to the owning brand or publisher. |
| name | Collector-facing collection name displayed in catalog and Vault experiences. |
| releaseStatus | Lifecycle state: DRAFT, READY_FOR_REVIEW, CHANGES_REQUESTED, APPROVED, PUBLISHED, or RETIRED (the same states as templates). |
| releaseWindow | Start and end dates that define when the collection can be issued, sold, or promoted. |

#### Collectible Template

| Field | Explanation |
|---|---|
| templateId | Unique identifier for the reusable collectible blueprint. |
| collectionId | Collection that owns the template. |
| displayName | Human-readable collectible name, such as a card or character name. |
| rarity | Commercial and collector-facing rarity classification. |
| editionSize | Maximum number of ADC instances that may be issued from this template. |

#### Media Asset

| Field | Explanation |
|---|---|
| mediaAssetId | Unique identifier for an image, video, animation, thumbnail, or related media file. |
| assetType | Type of media, such as IMAGE, VIDEO, ANIMATION, AUDIO, THUMBNAIL, or MODEL_3D. |
| storageUri | Authoritative object-storage location for the media file. |
| cdnUri | Delivery URL used by applications for optimized rendering. |
| checksum | Cryptographic checksum of the media file for file integrity verification. |

Design note: media checksums should prove the integrity of files only. Metadata, passport, and registry hashes should remain separate because they represent business snapshots rather than binary media files.

#### ADC / Authenticated Digital Collectible

| Field | Explanation |
|---|---|
| adcId | Stable internal identifier for the issued authenticated digital collectible. |
| templateId | Template from which the ADC was issued. |
| serialNumber | Unique edition number within the template supply. |
| assetStatus | Two separate fields: issuance_status (PENDING_ISSUANCE, ISSUED, ISSUANCE_FAILED, CANCELLED) and asset_status (ACTIVE, FROZEN, REVOKED, BURNED). |
| mintStatus | Blockchain registration state: NOT_SUBMITTED, SUBMITTED, CONFIRMED, or FAILED. |
| passportId / registryEntryId / tokenRefId | References connecting the ADC to its passport, official registry record, and optional blockchain proof. |

#### Collector

| Field | Explanation |
|---|---|
| collectorId | Internal account identifier for the collector. |
| displayName | Name for the collector and for support. It may be a real name, so it is never shown to other collectors. |
| nickname | Unique public name, chosen by the collector before writing in the community. Changeable every 30 days; a given-up one stays taken for 90 days (CM-01). |
| accountStatus | Account state such as ACTIVE, SUSPENDED, CLOSED, or UNDER_REVIEW. |
| kycStatus | Eligibility and compliance state if required for marketplace, trading, or custody operations. |

#### Custodial Wallet

| Field | Explanation |
|---|---|
| walletId | Internal wallet identifier. |
| collectorId | Collector account for whom the wallet is managed. |
| provider | Custody provider such as Fireblocks, BitGo, or internal custody. |
| walletAddress | Blockchain address that holds tokens. |
| walletStatus | Operational state such as ACTIVE, SUSPENDED, RECOVERY_PENDING, or CLOSED. |

#### Ownership Record

| Field | Explanation |
|---|---|
| ownershipId | Unique identifier for one ownership interval. |
| adcId | ADC being owned. |
| collectorId | Collector that owns or owned the ADC during the interval. |
| walletId | Custodial wallet associated with the ownership interval. |
| validFrom / validTo | Time range for the ownership record. The active owner has a null validTo value. |

#### Blockchain Token: On-Chain Proof Object

The BlockchainToken is the ERC-721 representation of the issued ADC on the selected blockchain network. It is not the Digital Passport and does not contain the full TCG object, artwork, marketplace state, collector profile, or evolving business history. Its primary role is to provide public, independently verifiable proof that the ADC was minted by the official contract and is currently held by a specific wallet.

| Field | Location | Explanation |
|---|---|---|
| contractAddress | On-chain and off-chain reference | Identifies the official ERC-721 contract that issued the token. This is one of the strongest authenticity signals. |
| tokenId | On-chain and off-chain reference | Unique token identifier inside the contract. Together with contractAddress, it forms the immutable blockchain identity of the ADC proof object. |
| ownerWalletAddress | On-chain state, mirrored off-chain | Wallet that currently holds the ERC-721 token. In the MVP, this is expected to be a custodial wallet managed for the collector. |
| mintTxHash | On-chain transaction reference | Blockchain transaction that minted or registered the token. Used for audit, reconciliation, and external verification. |
| blockNumber / logIndex | On-chain event reference | Used to uniquely identify and order blockchain events during reconciliation. This avoids relying only on transaction hash when multiple events are emitted by one transaction. |
| issuanceHash | Recommended on-chain anchor | Immutable hash of the original ADC issuance package, including the approved ADC identity, template reference, serial number, and issuance context. |
| initialPassportVersionHash | Recommended on-chain anchor or mint event | Hash of the first immutable Digital Passport snapshot created at issuance time. This proves the first approved passport state without storing the passport itself on-chain. |
| registryCheckpointHash | On-chain event or checkpoint | Hash anchor for a registry checkpoint. It can represent one registry state or a batch/root hash covering multiple registry and passport updates. |
| tokenStatus | Off-chain operational state | Internal state used by the Blockchain Service to track whether the token is pending, minted, transfer pending, transferred, frozen, recovered, or failed. |
| lastReconciledAt | Off-chain operational state | Timestamp of the last successful reconciliation between internal token state and observed blockchain state. |

Decided (D-04, B-06): later passport hashes are batched as periodic registry checkpoints; see [blockchain-contract-spec.md](blockchain-contract-spec.md). The original discussion: whether passport hash updates are written directly to contract storage, emitted only as blockchain events, or batched as periodic registry checkpoints. For the ADC platform, the recommended approach is to keep the original issuance proof immutable and anchor later Digital Passport versions through checkpoint events or registry roots, rather than overwriting token metadata.

#### Blockchain Event

| Field | Explanation |
|---|---|
| blockchainEventId | Internal identifier for one observed blockchain event. |
| tokenRefId | BlockchainToken record affected by the event. |
| eventType | Type such as MINT_CONFIRMED, TRANSFER_CONFIRMED, CHECKPOINT_EMITTED, FREEZE_CONFIRMED, or RECOVERY_CONFIRMED. |
| txHash / blockNumber / logIndex | Blockchain coordinates used to uniquely identify, order, and reconcile the event. |
| confirmationStatus | Indicates whether the event is observed, confirmed, finalized, or reverted. |

#### Digital Passport: Off-Chain Business Object

The Digital Passport is the collector-facing representation of the ADC’s identity, authenticity, and lifecycle. It is mutable as a business object because the current view can change after recovery events, registry updates, display events, or brand-approved metadata corrections. However, it must be immutable as a sequence of versions: every change creates a new DigitalPassportVersion with its own snapshot hash.

| Field | Explanation |
|---|---|
| passportId | Stable identifier for the Digital Passport associated with one ADC. |
| adcId | Links the passport to the issued ADC business object. |
| currentVersion | Pointer to the latest approved DigitalPassportVersion. |
| currentPassportHash | Hash of the latest approved passport snapshot. Read through the pointer, not stored twice. |
| latestSnapshotUri | Name of the current version, read through the pointer and not stored twice. |
| authenticityStatus | Current verification state, such as VERIFIED, SUSPICIOUS, DISPUTED, REVOKED, or RECOVERED. |
| status | Operational state of the passport, such as ACTIVE, LOCKED, ARCHIVED, or UNDER_REVIEW. |

#### Digital Passport Version: Immutable Snapshot

| Field | Explanation |
|---|---|
| passportVersionId | Unique identifier for one immutable passport snapshot. |
| passportId | Reference to the parent Digital Passport. |
| versionNumber | Monotonic version number that defines the ordered sequence of passport snapshots. |
| snapshotUri | Lasting name of this version, `urn:collectb:passport:{id}:{version}`. The payload is kept in the database (A-10); where a published copy lies is recorded apart. |
| snapshotHash | Cryptographic hash of the snapshot payload. Any change to the payload produces a different hash. |
| changeReason | Business reason for creating the version, such as INITIAL_ISSUANCE, TRANSFER, RECOVERY, BRAND_CORRECTION, DISPLAY_EVENT, or REGISTRY_UPDATE. |
| createdAt | When the version was created. Who caused it is in the record of the action, such as the refund. |
| checkpointId | Reference to the registry checkpoint that anchored this hash; kept in a table of its own, because a version is never updated (B-09). |
| supersedesVersionId | Not a column: versions are numbered without gaps, and each snapshot holds the hash of the one before. |

#### Registry Entry

| Field | Explanation |
|---|---|
| registryEntryId | Official platform registration identifier for the ADC. |
| adcId | Issued ADC represented by the registry entry. |
| registrationStatus | State such as REGISTERED, DISPUTED, REVOKED, or SUPERSEDED. |
| authenticityHash | Hash representing the approved ADC registration package. Written once, with its salt: the database refuses every change of an entry except its status, and the entry goes only with its card (SEC-14). |
| registeredAt | Timestamp when the official registration was created. |

#### Marketplace Listing

| Field | Explanation |
|---|---|
| listingId | Unique marketplace listing identifier. |
| adcId | ADC offered for sale or trade. |
| sellerCollectorId | Collector offering the ADC. |
| price / currency | Commercial asking price and currency. |
| listingStatus | State such as DRAFT, ACTIVE, RESERVED, SOLD, CANCELLED, or EXPIRED. |

Design note: marketplace listings should never become the ownership source of truth. Ownership must remain governed by OwnershipRecord and confirmed through custody/blockchain reconciliation.

#### Transaction

| Field | Explanation |
|---|---|
| transactionId | Unique identifier for a purchase, sale, trade, transfer, or issuance transaction. |
| transactionType | Business type such as PRIMARY_ISSUANCE, MARKETPLACE_SALE, TRADE, TRANSFER, or RECOVERY. |
| buyerCollectorId / sellerCollectorId | Participants in the transaction where applicable. |
| transactionStatus | State such as CREATED, RESERVED, PAYMENT_PENDING, SETTLED, FAILED, or CANCELLED. |

#### Settlement Record

| Field | Explanation |
|---|---|
| settlementId | Unique identifier for financial or operational settlement. |
| transactionId | Transaction being settled. |
| providerRef | External payment or settlement provider reference. |
| grossAmount / feeAmount / netAmount | Financial breakdown for the settlement. |
| paymentStatus | State such as NOT_REQUIRED, PENDING, SETTLED, FAILED, or REFUNDED. |

#### Vault Item

| Field | Explanation |
|---|---|
| vaultItemId | Unique identifier for the collector-facing Vault record. |
| collectorId | Collector whose Vault contains the item. |
| adcId | ADC displayed in the Vault. |
| ownershipId | Ownership record that authorizes the Vault item. |
| displayStatus / visibility | Controls whether the ADC appears publicly, privately, hidden, or archived in the Vault experience. |

#### History Event

| Field | Explanation |
|---|---|
| historyEventId | Unique identifier for a normalized timeline event. |
| subjectType / subjectId | Object affected by the event, such as ADC, Collector, Transaction, or Passport. |
| eventType | Business event classification used by timeline views. |
| sourceService | Service that produced the event. |
| eventTimestamp | Business time when the event occurred. |

#### ADC Timeline

| Field | Explanation |
|---|---|
| timelineId | Unique identifier for a materialized timeline view. |
| adcId | ADC whose lifecycle is represented by the timeline. |
| events | Ordered set of references to source events used to build the displayed timeline. |
| visibilityScope | Defines whether the timeline view is public, collector-only, brand-only, support-only, or compliance-only. |

#### Audit Event

| Field | Explanation |
|---|---|
| auditEventId | Unique immutable audit record identifier. |
| occurredAt | When it happened, set by the database. |
| action | Security or business action that occurred (list in D-11). |
| outcome | `SUCCESS`, `FAILURE` (tried and did not work) or `DENIED` (refused). |
| actorType / actorId | A user or a service with its id; the system or somebody unknown without one. |
| objectType / objectId | Object affected by the action, if there is one. |
| brandId | The brand it happened in, if there is one. |
| sourceIp / userAgent | Where the request came from. |
| correlationId | Trace identifier connecting related requests, events, and operations. |
| stateBefore / stateAfter | The change, as ids and states only. |

Design rule: the Digital Passport is mutable only through append-only version creation. The current passport row may point to the latest version, but previous versions must never be overwritten or deleted because they are part of the ADC provenance trail.

#### Packs and primary purchase

| Object | Main fields | Purpose |
|---|---|---|
| PackDefinition | brandId, collectionId, price, currency, saleWindow, cardCount, slots with rarity odds, status | What is offered for sale; reviewed and published like a template. |
| PurchaseOrder | buyerId, packDefinitionId, idempotencyKey, expiresAt, price snapshot, status | Ties the reserved serials to one payment. |
| Pack | packId, orderId, status, seal (keyed hash) | The instance a collector holds, sealed or opened. |
| BrandCommercialTerms | brandId, effectiveFrom, holdDuration, platformFee, payoutSchedule | The terms a sale keeps, whatever changes later. |

#### Sales between collectors

| Object | Main fields | Purpose |
|---|---|---|
| Bid | buyerId, templateId, price, currency, expiresAt, status | What a collector would pay for any copy of a card. |
| BidAnswer | bidId, sellerId, adcId, price, card charge, status | One exact card an owner would sell, and for how much. |
| TradeOrder | tradeId, answerId, buyerId, sellerId, adcId, price, card charge, expiresAt, payment fields, status | The sale and its one payment. |
| SellerPayout | sellerId, amount, idempotencyKey, the sales it covers | Money a seller took out. Written once. |

#### Supporting objects

| Object | Recommended Fields | Purpose |
|---|---|---|
| RegistryCheckpoint | checkpointId, registryEntryId, checkpointType, rootHash, includedVersionCount, blockchainTxHash, createdAt, createdBy | Anchors one or more registry or passport updates through a verifiable root hash while avoiding expensive per-update on-chain writes. |
| BlockchainEvent | blockchainEventId, tokenRefId, eventType, txHash, blockNumber, logIndex, fromWallet, toWallet, observedAt, confirmationStatus | Stores normalized blockchain observations for reconciliation, timeline enrichment, and failure recovery. |
| SettlementRecord | settlementId, transactionId, providerRef, paymentStatus, grossAmount, feeAmount, netAmount, currency, settledAt | Captures the settlement result of a marketplace sale, trade, or transfer workflow. |
| VaultItem | vaultItemId, collectorId, adcId, ownershipId, displayStatus, favorite, sortOrder, acquiredAt, visibility | Provides the collector-facing representation of an owned ADC inside the Vault without making the Vault the source of ownership truth. |

## 3. Services and module boundaries

The service catalog below is the logical decomposition. In the MVP these are modules inside one Platform API (see §1.3); only integration-heavy or operationally distinct capabilities (Blockchain/Custody, Notification/Audit processing) are candidates for separate deployment.

The catalog below is the logical view. In the code, one modular monolith holds these modules: identity, brand, catalog, collector, adc (ADC, ownership, packs as instances), custody, blockchain, pack (definitions), commerce (holds, payments, payouts), market (bids between collectors), community (brand chat), outbox, audit (the audit log), and platform-api, which composes them. The admin portal (Angular) and the collector web portal (Next.js) are built; the mobile app is not started.

### 3.1 Service catalog

The platform should define clear service ownership boundaries so that each service owns a specific part of the business domain and avoids overlapping data responsibility. The following service catalog describes the recommended responsibilities for the MVP and future scalable architecture.

| Service | Purpose | Main Responsibilities |
|---|---|---|
| History / Timeline Service | Owns queryable history views for ADCs, collectors, and transactions. | Builds and serves chronological timelines from ownership records, transactions, blockchain events, marketplace activity, audit events, and Digital Passport updates. Supports ADC history, card transaction history, collector activity history, provenance views, and collector-facing timeline APIs. |
| Identity Service | Owns authentication, authorization, and platform identity. | Manages login, OAuth2/OIDC flows, MFA, token issuance, session security, RBAC integration, and mapping external identities to internal platform users. |
| Collector Service | Owns the collector account and profile domain. | Manages collector profiles, account status, onboarding, preferences, KYC status, eligibility checks, suspension rules, and collector-facing account metadata. |
| Brand Service | Owns the brand domain and brand-side governance. | Manages brands, brand users, permissions, licensed properties, brand governance rules, and authorization to create collections or issue ADCs. |
| Catalog Service | Owns the collectible definition before an ADC is issued. | Manages collections, collectible templates, edition rules, rarity, traits, metadata requirements, media references, publishing status, and validation of whether a template can be issued. |
| ADC Service | Owns the issued Authenticated Digital Collectible lifecycle. | Creates ADCs from approved templates, manages issuance state, asset status, authenticity status, freeze and recovery state, Digital Passport linkage, Registry Entry linkage, ownership record coordination, and blockchain token linkage. |
| Custody / Wallet Service | Owns the platform-managed custody model for collectors. | Creates or resolves custodial wallets, integrates with Fireblocks or another custody provider, maps collectors to custody accounts, manages wallet status, supports future withdrawal to self-custody, and coordinates custody-related recovery workflows. |
| Blockchain Service | Owns blockchain integration and on-chain proof operations. | Registers ADC blockchain proof, submits ERC-721 transactions, monitors blockchain events, reconciles token state, stores contract and token references, handles idempotent transaction submission, and coordinates freeze, transfer, and recovery operations where supported. |
| Marketplace Service | Owns listing and discovery for collectible trading. | Manages marketplace listings, pricing, listing status, expiration, searchable marketplace views, seller validation, availability checks, and marketplace read models. |
| Pack Service | Owns what is sold as a pack. | Pack definitions, slots and rarity odds, frozen template lists, the review lifecycle and whether a pack can still be offered. Owns no pack instances or serials. |
| Commerce Service | Owns money for primary pack sales and for sales between collectors. | Trade orders and seller payouts; checkout holds, payments, transactions, settlement, the brand payout ledger and purchase orchestration, behind a payment provider port. |
| Market (`collectb-market`) | Owns bids between collectors. | Bids, answers with one card and a price, and hidden bids. Holds no money and no ownership; the sale itself is in Commerce. |
| Trading Service | Owns trade execution and settlement flow. | Coordinates purchase, sale, trade, reservation, payment, settlement, ownership transfer, and transaction status updates. |
| Community Service (CM-00) | Owns brand chat rooms. | Rooms, messages, acceptance of the rules, reports, blocks, mutes and bans, the moderation log and appeals. Knows nothing about what a collector owns. |
| Notification Service | Owns user and brand communication. | Sends transactional notifications for issuance, assignment, sale, transfer, recovery, freeze, failed operations, and security-sensitive events across email, push, and in-app channels. |
| Audit Service | Owns immutable operational and security audit history. | Records business-critical and security-sensitive events, including actor, action type, object reference, timestamp, source service, correlation ID, and investigation metadata for compliance and recovery use cases. |

### 3.2 Logical architecture

```text
Collector Web App     Brand / Admin Portals     Mobile App
        \                    |                     /
         \                   |                    /
          └──────────────────┼───────────────────┘
                             ▼
              Amazon API Gateway / ALB (ingress)
                             │
                ┌────────────────────────┐
                │  Spring Boot APIs      │   modular business contexts
                │  (Platform API)        │
                └────────────────────────┘
                             │
        ├─ Amazon Aurora PostgreSQL / RDS   (transactional data)
        ├─ Amazon ElastiCache for Redis     (sessions, caching)
        ├─ Amazon OpenSearch Service        (discovery)
        ├─ Amazon MSK / Kafka               (domain events)
        ├─ Amazon S3 + CloudFront           (media, card metadata files)
        │
        ▼
   Blockchain Service ──► Polygon (ERC-721 contract)
        │
        ▼
   Fireblocks custody (wallets / keys)
```

## 4. Core flows

The source document specifies the issuance and history flows in detail. The create-collection, verify, and transfer flows are *named* as deliverables (§8.2) and are drafted in [mvp-architecture-validation.md](mvp-architecture-validation.md). The pack purchase flow, added later, is in §4.3.

### 4.1 Issue an ADC and register blockchain proof

This sequence describes how a licensed brand issues an Authenticated Digital Collectible (ADC), registers its blockchain proof, and assigns it to a collector through the platform’s custodial model. The flow assumes that the collection and collectible template already exist and that the collector account is already registered.

##### Flow Participants

- Brand Portal: User interface used by the brand to initiate minting.
- API Gateway: Entry point that authenticates and routes the request.
- Brand Service: Validates brand permissions, collection ownership, and minting rights.
- Catalog Service: Validates the collectible template, edition rules, metadata, and media assets.
- Collector Service: Validates that the target collector exists, is active, and is eligible to receive the minted collectible.
- ADC Service: Creates the ADC and owns the off-chain issued asset lifecycle.
- Custody Service: Resolves or creates the collector’s custodial wallet.
- Blockchain Service: Submits the mint transaction to the blockchain and reconciles the result.
- Smart Contract: ERC-721 contract that registers the ADC’s blockchain proof and emits the on-chain event.
- Audit Service: Records important business, security, and compliance events.
- Notification Service: Notifies the collector and brand after the minting flow completes.

##### Issuance and Minting Sequence

| Step | Interaction | Description |
|---|---|---|
| 1 | Brand Portal → API Gateway | The brand submits an ADC issuance request for a specific collectible template, target collector, and optional edition parameters. |
| 2 | API Gateway → Brand Service | The platform authenticates the brand user and validates that the brand is authorized to mint collectibles for the selected collection. |
| 3 | Brand Service → Catalog Service | The platform validates the collectible template, edition supply rules, metadata completeness, and publishing status. |
| 4 | Catalog Service → Collector Service | The platform validates that the target collector exists, is active, and is eligible to receive the collectible. |
| 5 | Collector Service → ADC Service | The platform creates a new ADC in a pending issuance state, re-checking eligibility inside the same transaction. |
| 6 | ADC Service → Custody Service | The platform resolves the target collector’s custodial wallet or creates one if the collector does not yet have an active wallet. |
| 7 | ADC Service → Blockchain Service | The platform sends a blockchain proof registration command containing the ADC ID, issuance hash, initial passport snapshot hash, destination custodial wallet, and idempotency key. |
| 8 | Blockchain Service → Smart Contract | The blockchain service submits the ERC-721 registration transaction to the configured blockchain network, such as Polygon. |
| 9 | Smart Contract → Blockchain Service | The blockchain emits a mint event containing the contract address, token ID, transaction hash, owner wallet, and block number. |
| 10 | Blockchain Service → ADC Service | The blockchain service confirms the registration result and updates the ADC with the blockchain token reference. |
| 11 | ADC Service → Ownership Record | The platform creates the initial ownership record linking the collector, ADC, custodial wallet, and blockchain token. |
| 12 | ADC Service → Audit Service | The platform records ADC issuance, validation results, blockchain proof registration, ownership assignment, and final issuance status. |
| 13 | ADC Service → Notification Service | The collector and brand are notified that the ADC was issued, registered, and assigned successfully. |

##### Text-Based Sequence Diagram

Brand Portal → API Gateway: submit ADC issuance request

API Gateway → Brand Service: authenticate and authorize brand

Brand Service → Catalog Service: validate template, edition, metadata, and publishing rules

Catalog Service → Collector Service: validate target collector eligibility

Collector Service → ADC Service: create ADC as PENDING_ISSUANCE, re-checking eligibility in the same transaction

ADC Service → Custody Service: resolve collector custodial wallet

ADC Service → Blockchain Service: request blockchain proof registration with idempotency key

ADC Service → Digital Passport Version: create immutable initial passport snapshot and hash

Blockchain Service → Smart Contract: register ADC proof as ERC-721 token

Smart Contract → Blockchain Service: emit mint event with token ID and transaction hash

Blockchain Service → ADC Service: confirm token reference

ADC Service → Ownership Record: assign initial owner

ADC Service → Audit Service: record issuance audit trail

ADC Service → Notification Service: notify collector and brand

##### Reliability, Security, and Reconciliation Notes

- Idempotency: Every ADC issuance request should include an idempotency key so retries do not create duplicate blockchain proofs.
- Pending state: The ADC should be created before the blockchain transaction and marked as PENDING_ISSUANCE until confirmation is received.
- Reconciliation: Blockchain events should be monitored independently and reconciled against internal mint records.
- Failure handling: If blockchain proof registration fails, the ADC moves to ISSUANCE_FAILED. The brand decides whether to try again, with the same serial, or to cancel, which frees the serial. It is called failed only when no token can appear any more; an outage only delays.
- Order as built (A-12): ownership, registry entry and first passport version are stored with the pending ADC, before custody and the chain are asked, and the ADC is issued when the chain confirms the token.
- Auditability: All critical actions should be written to the audit log, including who initiated the issuance, which template was used, which ADC was created, and which wallet received the blockchain token.
- Custody security: The collector should not directly control the private key in the MVP. The blockchain token that represents the ADC should be held in the platform-managed custodial wallet.

### 4.2 View ADC history and timeline

| Step | Interaction | Description |
|---|---|---|
| 1 | Collector App / Brand Portal → API Gateway | User requests the history of an ADC, card transaction history, or collector activity timeline. |
| 2 | API Gateway → Identity Service | The platform authenticates the user and validates whether the user is allowed to view the requested history scope. |
| 3 | API Gateway → History / Timeline Service | The request is routed to the timeline read model for ADC history, collector history, or transaction history. |
| 4 | History / Timeline Service → ADC Service | The service resolves ADC identity, current status, Digital Passport reference, and Registry Entry reference. |
| 5 | History / Timeline Service → Ownership / Transaction Sources | The service retrieves ownership records, transaction records, marketplace activity, and transfer events related to the ADC or collector. |
| 6 | History / Timeline Service → Blockchain Service | The service enriches the timeline with blockchain proof events such as token registration, transfer confirmation, freeze, or recovery events. |
| 7 | History / Timeline Service → Audit Service | The service includes auditable lifecycle events that are safe to expose based on the requester’s role and permissions. |
| 8 | History / Timeline Service → API Gateway | The service returns a chronological timeline with event type, timestamp, actor display, source, and public/private visibility rules applied. |
| 9 | API Gateway → Collector App / Brand Portal | The UI renders the ADC history, transaction history, or collector timeline in a user-friendly format. |

Design rule: ADC history must be complete and immutable from a business perspective, but UI visibility must be role-based. Collectors should see public ownership and transaction history, while support, brand admins, and compliance users may see additional operational or security-sensitive events.

#### Timeline read models and history sources

The platform must support a complete history view for each ADC and each collector. This history should allow collectors, brands, support teams, and compliance users to see how an ADC was created, assigned, transferred, listed, sold, frozen, recovered, displayed, or otherwise updated over time.

| History View | Description | Primary Sources |
|---|---|---|
| ADC History | Shows the full lifecycle of a specific ADC, including issuance, ownership changes, marketplace activity, custody events, blockchain proof updates, freeze/recovery actions, and Digital Passport updates. | ADC, OwnershipRecord, Transaction, BlockchainToken, DigitalPassport, RegistryEntry, AuditEvent, HistoryEvent |
| Transaction History | Shows all commercial or transfer-related activity for an ADC or collector, including primary issuance, sale, trade, transfer, reservation, cancellation, and settlement status. | Transaction, MarketplaceListing, OwnershipRecord, AuditEvent, BlockchainToken |
| Collector History | Shows a collector-facing activity timeline across all owned or previously owned ADCs, including received ADCs, completed sets, trades, marketplace purchases, transfers, recovery events, and Vault activity. | Collector, OwnershipRecord, Transaction, Wallet, AuditEvent, HistoryEvent |
| Digital Passport Timeline | Shows the curated history that becomes part of the ADC’s identity, including authenticity, ownership milestones, display history, special events, Twin Pair status, and notable lifecycle events. | DigitalPassport, HistoryEvent, OwnershipRecord, Transaction, RegistryEntry |

The History / Timeline Service should not become the system of record for ownership, trading, custody, or blockchain state. Instead, it should build read-optimized timeline views from authoritative domain events and source records. This keeps history query performance high while preserving strong ownership boundaries across the platform.

### 4.3 Buy, open and transfer a sealed pack

Unlike the issuance flow in §4.1, which a brand starts and nobody pays for, here a collector pays and the cards are created by the system.

```mermaid
sequenceDiagram
    actor Collector
    participant API as Platform API
    participant Pay as Payment provider (mock)
    participant ADC as ADC and serials
    participant Chain as Custody and blockchain
    Collector->>API: Checkout with idempotency key
    API->>ADC: Reserve serials and draw hidden contents (hold)
    API->>Pay: Authorize, then capture
    Pay-->>API: Confirmed
    API->>ADC: Create ADCs, record ownership, seal the pack
    API->>Chain: Resolve wallet, mint the pack as one batch
    Chain-->>API: Confirmed: cards become ISSUED
    Collector->>API: Open the pack, or transfer it sealed
```

- A payment that fails or a hold that expires releases the serials; no cards are created.
- Money is taken before the pack is filled.
- A pack can be transferred only once every card is `ISSUED`, and passed on again only after its previous transfer is confirmed on the chain.
- A buyer who is suspended, closed or ineligible gets no wallet and nothing is minted for them until reinstated.
- A mint that cannot progress is flagged as stuck for a platform operator to retry or release.
- A refund voids the pack at once. Its tokens are burned afterwards, retried until the chain confirms, with an alert when a burn is stuck.
- Designed and not yet built: the one-time reveal of its address and the salt on the chain at opening (until then a token carries only a generic placeholder), and a real payment provider.

### 4.4 Send a single card

A collector gives one card to another collector, free (decided and built 2026-12-27). Details: [collector-trading.md](collector-trading.md).

1. The recipient gives the sender their collector code: random, replaceable, and it shows nothing about them.
2. The sender offers the card to that code. The card is reserved for up to 7 days and stays the sender's. A sender has at most 10 open offers and makes at most 30 a day.
3. The recipient accepts or declines; the sender can cancel until then.
4. On accept, ownership moves in the ledger at once and the blockchain transfer follows. A failed chain transfer is retried and never moves ownership back.

- Only an issued, active card outside a sealed pack can be sent, and only after its last transfer, and its pack's, is confirmed on the chain. A card whose pack was refunded cannot be sent.
- An unknown code and one whose owner may not receive cards get the same answer. Neither side sees the other's name or id.

### 4.5 Bid for a single card

A collector buys one card from another collector (decided and built 2026-12-27, test payments only). Details: [collector-trading.md](collector-trading.md).

1. The buyer opens a card in Collections, names a price in US dollars and keeps the bid open for 7, 14 or 30 days. Nothing is charged. At most 10 bids are open at once.
2. Every collector who owns a copy they can sell sees the bid under Offers. They offer one exact card at the bid price or a higher one, and see first what they receive after the card payment charge.
3. The buyer sees each offered card's serial number and price, and chooses one. The card is reserved for 10 minutes.
4. The buyer pays. Both collectors and the card are checked again before the money is taken.
5. Once the payment is confirmed, ownership moves in the ledger and the blockchain transfer follows. If the card can no longer move, the buyer is refunded.
6. The seller can withdraw the money at once.

- The buyer is never told how many collectors own the card, or that none do, because that would show what sealed packs hold. Neither side sees the other's name or id.
- Buyers and sellers both pass the age and place checks. The platform and the brand earn nothing.
- Which cards can be sold is the same as which can be sent (§4.4).

## 5. Identity and access control

The identity milestone is the first implementation step: it must exist before Brand, Catalog, issuance, custody, or blockchain work depends on it.

The first implementation milestone should establish the minimum secure identity foundation required before building Brand, Catalog, ADC issuance, custody, blockchain, marketplace, or support workflows. The goal is not to build a full enterprise identity product on day one, but to prove that the platform can authenticate users, issue trusted tokens, assign roles, enforce scoped permissions, and map authenticated identities to collector, brand, admin, support, compliance, service, or system actors.

This milestone should produce a reusable identity layer that every other module can depend on. Brand users should be authorized only within their assigned brand scopes, collectors should access only their own account context, service accounts should call internal APIs explicitly as non-human actors, and privileged actions should require stronger permissions and auditability.

### 5.1 Milestone Scope

- Support collector registration and login using email/password for the MVP.
- Support brand user, platform admin, support user, compliance user, service account, and system actor identities.
- Issue OAuth2/OIDC-compatible access tokens with stable identity, actor type, roles, permissions, and scope claims.
- Implement role-based and permission-based authorization for collector, brand, platform, support, compliance, and service-account actions.
- Support brand-scoped authorization so brand users can only access resources belonging to their assigned brand.
- Map authenticated identities to domain objects such as Collector, Brand Membership, Platform Admin, Support Agent, Compliance User, and Service Account.
- Emit audit events for login, failed login, token issuance, role changes, permission changes, privileged access, and access denial. The event names, the fields and what is never stored are decided in D-11 ([mvp-architecture-validation.md](mvp-architecture-validation.md)); built (E-04), and readable by platform administrators in the admin portal (E-05, E-11).

### 5.2 Identity Tables and Role Model

The Identity Service should store authenticated users, credentials, roles, permissions, and scoped role assignments in separate but related tables. This keeps authentication concerns independent from business domains while allowing one user to hold multiple scoped roles, such as a collector account plus brand access for one or more brands.

| Table | Purpose | Recommended Fields |
|---|---|---|
| PLATFORM_USER | Stores the authenticated platform identity for human and non-human actors. | user_id, email, display_name, actor_type, account_status, email_verified_at, created_at, updated_at, last_login_at, created_by, disabled_reason, version |
| IDENTITY_CREDENTIAL | Stores authentication method metadata and secrets separately from the user identity. | credential_id, user_id, provider, credential_type, credential_ref, status, created_at, last_used_at |
| REMEMBERED_BROWSER | Browsers an account signed in with, so that wrong passwords typed there are counted apart (SEC-05). Signs nobody in. | browser_id, user_id, token_hash, last_used_at, expires_at |
| ROLE | Defines reusable roles such as COLLECTOR, BRAND_VIEWER, BRAND_EDITOR, BRAND_ADMIN, BRAND_ISSUER, PLATFORM_ADMIN, SUPPORT_AGENT, COMPLIANCE_OFFICER, and SERVICE_ACCOUNT. | role_id, role_name, description, role_type, is_privileged |
| PERMISSION | Defines fine-grained actions that can be granted through roles. | permission_id, permission_key, resource_type, action, description |
| ROLE_PERMISSION | Maps roles to permissions. | role_permission_id, role_id, permission_id |
| ROLE_ASSIGNMENT | Connects users to roles within explicit platform, brand, collector, support, compliance, or service scopes. | role_assignment_id, user_id, role_id, scope_type, scope_id, status, assigned_at, assigned_by |

Design rule: The PLATFORM_USER table answers who the actor is, while ROLE_ASSIGNMENT answers what the actor can do and in which scope. Roles should not be stored directly as a single field on the user because one user may be a collector, a brand admin for one brand, and a viewer for another brand at the same time.

#### 5.2.1 PLATFORM_USER Table Design

The PLATFORM_USER table is the core identity table. It represents a login-capable actor in the system before that actor is mapped to a business object such as collector, brand membership, platform admin, support user, compliance user, service account, or system actor.

Core principle: PLATFORM_USER answers “Who authenticated?” while collector, brand membership, role assignment, and service-account tables answer “What business profile does this identity represent?” and “What is this identity allowed to do?”

| Field | Purpose | Notes |
|---|---|---|
| user_id | Immutable internal identity key. | Use in tokens, audit events, role assignments, and domain mappings. Prefer UUID or stable platform-generated ID. |
| email | Human login email or primary contact email. | Unique for human login accounts, normalized to lowercase, nullable for service accounts, and not used as the primary identifier. |
| display_name | Identity-facing display name for admin, audit, and support views. | Separate from public collector nickname or brand-facing display profile. |
| actor_type | Classifies the identity type. | Recommended values: COLLECTOR, BRAND_USER, PLATFORM_ADMIN, SUPPORT_USER, COMPLIANCE_USER, SERVICE_ACCOUNT, SYSTEM. Actor type is not the same as role. |
| account_status | Controls whether the identity may authenticate. | Recommended values: PENDING_VERIFICATION, ACTIVE, LOCKED, DISABLED, SUSPENDED, DELETED. |
| email_verified_at | Timestamp proving email verification. | Null means the email is not verified. |
| created_at / updated_at | Lifecycle timestamps. | Used for auditing, lifecycle management, reporting, and operational traceability. |
| last_login_at | Timestamp of the latest successful authentication. | Used for security monitoring, inactive-account detection, and support investigation. |
| created_by | Identifies who or what created the identity. | Useful for self-registration, brand user onboarding, admin-created accounts, and service account creation. |
| disabled_reason | Explains why an account is locked, disabled, or suspended. | Supports support workflows, risk review, and audit analysis. |
| version | Optimistic-lock field. | Prevents concurrent identity updates from overwriting each other. |

Do not store in PLATFORM_USER: password hashes, MFA secrets, OAuth provider secrets, roles as direct columns, brand IDs, collector profile details, KYC data, vault preferences, custody references, wallet addresses, ADC ownership state, or blockchain token state. These belong in dedicated credential, role assignment, collector, custody, ownership, or blockchain tables.

#### 5.2.2 IDENTITY_CREDENTIAL Table Design

The IDENTITY_CREDENTIAL table stores authentication method metadata for a Platform User. One Platform User may have multiple credentials over time, such as local password login, social login, brand SSO, MFA factors, service credentials, or future passkeys. This separation keeps authentication details out of PLATFORM_USER while allowing credential types to evolve independently.

IDENTITY_CREDENTIAL should store credential metadata, safe references, and hashed or encrypted authentication material only. Raw secrets, plaintext passwords, private keys, OAuth client secrets, TOTP seeds, and service account secrets should not be stored directly in this table unless protected through an approved secret-management and encryption model.

| Field | Purpose | Notes |
|---|---|---|
| credential_id | Immutable identifier for one authentication credential. | Primary key for the credential record. A user may have multiple credential records. |
| user_id | References the Platform User that owns the credential. | Creates the relationship platform_user 1 to 0..* identity_credential. |
| provider | Identifies the source of the credential. | Recommended values: LOCAL, GOOGLE, APPLE, BRAND_SSO, SERVICE_CREDENTIAL, PASSKEY. |
| credential_type | Classifies the credential mechanism. | Recommended values: PASSWORD, OIDC, SAML, MFA_FACTOR, API_CLIENT, PASSKEY. |
| provider_subject | External user or subject identifier from an identity provider. | Used for OIDC or SAML identities. Null for local password credentials unless an external provider is involved. |
| credential_ref | Safe reference to stored secret material or external credential metadata. | May point to a secret manager record, passkey credential ID, IdP configuration, or service-client reference. |
| password_hash | Secure password hash for local password credentials. | Only populated for LOCAL PASSWORD credentials. Never store plaintext passwords. |
| password_algorithm | Records which hashing algorithm produced the password hash. | Use to support upgrades and migration. Recommended value for new credentials: ARGON2ID. |
| status | Lifecycle state of the credential. | Recommended values: PENDING_VERIFICATION, ACTIVE, LOCKED, REVOKED, EXPIRED, DISABLED. |
| created_at / updated_at / last_used_at | Lifecycle and latest-use timestamps. | Used for audit, credential rotation, suspicious activity detection, and inactive-credential cleanup. |
| expires_at / revoked_at / revoked_reason | Expiration and revocation metadata. | Useful for temporary service credentials, compromised credentials, recovery flows, and security incident response. |
| version | Optimistic-lock field. | Prevents concurrent credential changes from silently overwriting each other. |

### 5.3 Token and Session Design

- Use short-lived access tokens and refresh tokens where needed.
- Include stable claims for user_id, actor_type, role names, permission keys, scope_type, scope_id, authentication strength, and correlation ID.
- Do not expose credential details, password hashes, MFA secrets, custody references, or private operational data in tokens.
- Require step-up authentication for privileged operations such as template approval, ADC issuance, freeze, recovery, custody changes, and role administration.
- Second factor (D-09): an authenticator app is the built factor and passkeys follow. SMS is not offered and email codes are not a factor. A step-up is good for 10 minutes. It covers template and pack review and publishing, refunds, issuing and cancelling ADCs, custody changes, account, role and permission administration and brand status changes; each operation is switched on by its own task, so this is the rule and not a statement that all are built. A development-only bypass exists and startup fails if it is on in production.
- Wrong passwords are limited (SEC-03): after 5 in a row an account takes no password for 1 minute, growing to at most 15, on the login page and the login API alike. The answer never says whether the account exists or is paused. A browser the account signed in with in the last 90 days has a count of its own (SEC-05), recognised by a cookie that signs nobody in; only the hash of its random token is stored (`remembered_browser`, platform_user 1 to 0..10). Registrations are limited to 30 an hour per public address (SEC-10).
- The session cookie of the login page is only sent over HTTPS and cannot be read by scripts; only local development allows plain http (SEC-09). Where a load balancer ends HTTPS, it must also send `Strict-Transport-Security`. Outside development the API does not start unless its own public addresses are https with a public host name (SEC-12).
- The application's database login (`collectb_app`) reads and writes rows and cannot change tables or switch off the triggers that keep the audit log, pack draws and passports written once (PK-26). It can still delete the row of a card that was not in a pack, and the card's passport and registry entry with it; the application never does, and PK-27 takes that right away. The operator creates it with a password of its own before the first start. While the application updates the schema itself, its settings also hold the owner's login; a deployment can update the schema in a separate step and start the application with `spring.liquibase.enabled=false` and without that login.
- A sign-in returns only to the origins of the two portals named in the settings (`collectb.oauth2.clients.admin-origins` and `collector-origins`). Only development names addresses of the computer itself. Outside development the API does not start without public https origins, or when a portal is stored with other addresses than the settings name (SEC-13). The collector portal's build stops unless it is given its public https addresses.

### 5.4 Authorization Rules

- Collectors may access only their own collector account, vault, ownership records, and eligible public ADC information.
- Brand users may access only collections, templates, issuance workflows, and reports inside their assigned brand scope.
- Issuing ADCs (D-06) needs the privileged brand-scoped role `BRAND_ISSUER`, granted per brand by a Brand Admin, with `ADC:ISSUE`, `ADC:READ` and `ADC:CANCEL`. `BRAND_ADMIN` holds `ADC:READ` and `ADC:CANCEL` only; Platform Admin, Brand Editor and Brand Viewer hold none. Nobody may grant the role to themselves, and no second approver is needed for now. Cards from a pack sale are created by the system and need no issuer.
- Platform admins require privileged permissions for cross-brand configuration and platform-level administration.
- A permission that acts on all brands or collectors cannot be given to a role of a brand or a collector. `PLATFORM_` permissions and `AUDIT_EVENT:READ` go to roles of type PLATFORM only (SEC-08); every key ending in `_ANY`, and those for refunds, payout runs, mint operations, purchase restrictions and the staff areas, to types PLATFORM, SUPPORT, COMPLIANCE and SERVICE (SEC-11). None of them can be renamed.
- Support and compliance users require purpose-specific permissions and should receive limited, auditable access.
- Service accounts must be explicitly scoped and must not be treated as collector or brand human users.

### 5.5 Brand Editor Permission Specification

The BRAND_EDITOR role prepares and maintains collections, collectible templates, metadata, traits, and media for an assigned Brand. The role is Brand-scoped and may validate, preview, and submit content for review, but may not approve, publish, issue, mint, administer users, or perform asset-lifecycle operations.

**Brand Editor — Collection and Collectible Template Permissions**

| Permission Key | Allowed Operation |
|---|---|
| COLLECTION:READ | View collections belonging to the assigned Brand. |
| COLLECTION:CREATE | Create a collection in DRAFT state. |
| COLLECTION:UPDATE | Edit collection details while the collection is in DRAFT or CHANGES_REQUESTED. |
| COLLECTION:DELETE | Delete a draft collection only when it has no issued ADCs and has not been submitted for review. |
| COLLECTION:SUBMIT_FOR_REVIEW | Submit a completed collection for approval. |
| COLLECTION:WITHDRAW_FROM_REVIEW | Return a submitted collection to DRAFT before review is completed. |
| TEMPLATE:READ | View collectible templates within the assigned Brand. |
| TEMPLATE:CREATE | Create a template under a Brand-owned collection. |
| TEMPLATE:UPDATE | Edit a template in DRAFT or CHANGES_REQUESTED state. |
| TEMPLATE:DELETE | Delete a draft template that has not produced any ADCs. |
| TEMPLATE:CLONE | Create a new draft template from an existing Brand template. |
| TEMPLATE:SUBMIT_FOR_REVIEW | Submit a completed template for approval. |
| TEMPLATE:WITHDRAW_FROM_REVIEW | Return a submitted template to DRAFT before approval. |
| TEMPLATE:VIEW_VALIDATION_RESULTS | View schema, metadata, supply, and media validation results. |

**Brand Editor — Metadata, Media, Review, and Reporting Permissions**

| Permission Key | Allowed Operation |
|---|---|
| COLLECTIBLE_METADATA:READ | View template metadata and metadata versions. |
| COLLECTIBLE_METADATA:CREATE | Create metadata for a draft template. |
| COLLECTIBLE_METADATA:UPDATE | Modify metadata before template approval. |
| COLLECTIBLE_METADATA:VALIDATE | Run metadata-schema and business-rule validation. |
| COLLECTIBLE_TRAIT:MANAGE | Add, edit, reorder, or remove traits on a draft template. |
| rarity:assign | Assign an allowed rarity classification to a draft template. |
| EDITION_SIZE:PROPOSE | Define or change the proposed edition size before approval; this does not authorize approval or post-approval increases. |
| MEDIA_ASSET:READ | View Brand media assets. |
| MEDIA_ASSET:UPLOAD | Upload artwork, images, video, animation, audio, thumbnails, or 3D assets. |
| MEDIA_ASSET:UPDATE_METADATA | Edit media title, description, type, usage, and accessibility metadata. |
| MEDIA_ASSET:REPLACE | Replace media attached to a DRAFT or CHANGES_REQUESTED template. |
| MEDIA_ASSET:DELETE | Delete an unused asset not referenced by an approved or issued collectible. |
| MEDIA_ASSET:ATTACH / MEDIA_ASSET:DETACH | Add or remove media references on draft collections or templates. |
| MEDIA_ASSET:VIEW_VALIDATION_RESULTS | View file-integrity, format, size, malware-scan, and processing results. |
| REVIEW_STATUS:READ | View submission, review, approval, and rejection status. |
| REVIEW_COMMENT:READ / REVIEW_COMMENT:CREATE | View reviewer comments and add responses or clarifications. |
| CHANGE_REQUEST:RESOLVE | Update content and mark requested changes as addressed. |
| CONTENT_PREVIEW:READ | Preview how a collection or template will appear to collectors. |
| CATALOG_REPORT:READ | View catalog completeness and validation reports for the assigned Brand. |
| ISSUANCE_SUMMARY:READ | View aggregate issuance counts for Brand templates. |
| AUDIT_EVENT:READ_OWN_ACTIONS | View audit events generated by the editor’s own actions. |

#### Explicitly Excluded Permissions

The BRAND_EDITOR role must not include: COLLECTION:APPROVE, COLLECTION:PUBLISH, COLLECTION:RETIRE, TEMPLATE:APPROVE, TEMPLATE:PUBLISH, TEMPLATE:RETIRE, EDITION_SIZE:APPROVE, EDITION_SIZE:INCREASE_AFTER_APPROVAL, ADC:CREATE, ADC:ISSUE, ADC:MINT, ADC:ASSIGN, ADC:FREEZE, ADC:RECOVER, ADC:BURN, DIGITAL_PASSPORT:APPROVE, REGISTRY_ENTRY:CREATE, BLOCKCHAIN_TRANSACTION:SUBMIT, CUSTODIAL_WALLET:MANAGE, BRAND_USER:CREATE, BRAND_USER:UPDATE, BRAND_USER:DISABLE, ROLE:ASSIGN, PERMISSION:GRANT, BRAND_GOVERNANCE:UPDATE, BRAND:ACTIVATE, BRAND:SUSPEND, or BRAND:REVOKE.

#### Scope and Enforcement Rules

- Evaluate every permission with scope_type = BRAND and the assigned brand_id.
- Allow access only to collections, templates, metadata, and media owned by that Brand.
- Make approved or published templates read-only unless an authorized change workflow moves them to CHANGES_REQUESTED.
- Prevent the editor from approving content they created or modified.
- Prevent the editor from triggering ADC creation, blockchain minting, ownership assignment, custody operations, or post-approval supply increases.
- Generate an audit event for every create, update, delete, upload, submission, and withdrawal action.
- Block destructive operations when an object is approved, published, referenced by an ADC, or required for provenance.
- Require recent authentication for submission to approval; approval and issuance remain separate privileged operations.

### 5.6 Platform Administrator Permission Specification

The PLATFORM_ADMIN role provides platform-wide governance and operational administration. It manages Brand onboarding and lifecycle, platform identities, scoped role assignments, approved platform configuration, cross-Brand operational visibility, and administrative audit access. It is not an unrestricted superuser and must not normally create Brand catalog content, issue ADCs, operate custody assets, submit blockchain transactions, or perform exceptional asset-lifecycle actions.

**Platform Administrator — Brand Governance Permissions**

| Permission Key | Allowed Operation |
|---|---|
| BRAND_APPLICATION:READ | View submitted Brand applications and supporting evidence. |
| BRAND_APPLICATION:REVIEW | Start and manage an application review. |
| BRAND_APPLICATION:REQUEST_INFORMATION | Request missing or additional evidence from an applicant. |
| BRAND_APPLICATION:APPROVE | Approve a verified Brand application with a recorded decision. |
| BRAND_APPLICATION:REJECT | Reject an application with a recorded reason. |
| BRAND:READ | View any Brand and its platform status. |
| BRAND:CREATE | Create a Brand tenant only from an approved Brand application. |
| BRAND:UPDATE | Update platform-controlled Brand information. |
| BRAND:ACTIVATE | Authorize an approved Brand to operate. |
| BRAND:SUSPEND | Temporarily block Brand operations. |
| BRAND:REINSTATE | Restore an eligible suspended Brand. |
| BRAND:REVOKE | Permanently remove Brand authorization through a controlled workflow. |
| BRAND_GOVERNANCE:READ | View Brand governance and approval policies. |
| BRAND_GOVERNANCE:UPDATE | Configure approved platform-enforced Brand policies. |

**Platform Administrator — Identity Administration Permissions**

| Permission Key | Allowed Operation |
|---|---|
| USER:READ | View platform identity and account status. |
| USER:CREATE | Create approved internal administrative, support, or compliance identities. |
| USER:UPDATE | Update platform-controlled identity attributes. |
| USER:ENABLE / USER:DISABLE | Enable an authorized account or prevent it from authenticating. |
| USER:UNLOCK | Unlock an account after the required verification. |
| USER:REVOKE_SESSIONS | Terminate active sessions and refresh tokens. |
| ROLE:READ | View available roles and their permission composition. |
| ROLE_ASSIGNMENT:READ | View platform- and Brand-scoped role assignments. |
| ROLE_ASSIGNMENT:CREATE | Assign an allowed role within an authorized scope. |
| ROLE_ASSIGNMENT:REVOKE | Remove a role assignment through an audited workflow. |
| SERVICE_ACCOUNT:READ | View service-account metadata and operational status. |
| SERVICE_ACCOUNT:CREATE | Create an approved non-human identity with explicit scope. |
| SERVICE_ACCOUNT:DISABLE | Disable a service account. |
| SERVICE_CREDENTIAL:ROTATE | Initiate credential rotation without exposing the secret. |

**Platform Administrator — Operational Visibility and Configuration Permissions**

| Permission Key | Allowed Operation |
|---|---|
| COLLECTION:READ | View collections across Brands for platform administration. |
| TEMPLATE:READ | View collectible templates across Brands. |
| ADC:READ | View ADC lifecycle and operational state. |
| ISSUANCE:READ | View issuance requests and results. |
| REGISTRY_ENTRY:READ | View registry records. |
| BLOCKCHAIN_TRANSACTION:READ | View blockchain submission and reconciliation status. |
| CUSTODIAL_WALLET:READ_METADATA | View non-secret wallet metadata and operational status. |
| PLATFORM_REPORT:READ | View platform-wide operational reports. |
| AUDIT_EVENT:READ | View administrative audit events across platform scopes, subject to purpose and data-minimization controls. Built (E-05): needs a platform-scoped role and can only be granted to one (SEC-08), shows people as ids, and every read is recorded. |
| PLATFORM_CONFIGURATION:READ | View platform-level configuration. |
| PLATFORM_CONFIGURATION:UPDATE | Modify approved non-secret platform settings. |
| FEATURE_FLAG:READ / FEATURE_FLAG:UPDATE | View or change approved capability rollout state. |
| REFERENCE_DATA:MANAGE | Manage controlled values such as supported countries, asset types, and statuses. |
| INTEGRATION_CONFIGURATION:READ | View integration status and non-secret configuration. |
| MAINTENANCE_MODE:MANAGE | Enable or disable controlled maintenance mode. |

#### Explicitly Excluded Permissions

The normal PLATFORM_ADMIN role must not include: COLLECTION:CREATE, COLLECTION:UPDATE, TEMPLATE:CREATE, TEMPLATE:UPDATE, TEMPLATE:APPROVE, ADC:ISSUE, ADC:MINT, ADC:ASSIGN, BLOCKCHAIN_TRANSACTION:SUBMIT, CUSTODIAL_WALLET:CREATE, CUSTODIAL_WALLET:TRANSFER, CUSTODIAL_WALLET:EXPORT_KEY, OWNERSHIP:TRANSFER, ADC:FREEZE, ADC:RECOVER, ADC:BURN, AUDIT_EVENT:DELETE, AUDIT_EVENT:UPDATE, SECRET:READ, SIGNING_KEY:READ, PERMISSION:CREATE, or unrestricted ROLE:UPDATE. The permission catalog should be version-controlled and deployed with the application rather than manufactured at runtime by an administrator.

#### Separation-of-Duties Roles

- PLATFORM_SECURITY_ADMIN: manages identity security, privileged role assignments, authentication policy, session revocation, and service credentials.
- PLATFORM_COMPLIANCE_ADMIN: manages licensing evidence, investigations, compliance holds, disputes, and sensitive compliance audit access.
- PLATFORM_OPERATIONS_ADMIN: monitors integrations, failed workflows, reconciliation, controlled retries, and maintenance mode without changing business approvals.
- PLATFORM_ASSET_OPERATOR: performs exceptional freeze, recovery, burn, or ownership-correction actions under case-based and dual-approval controls.
- PLATFORM_SUPER_ADMIN: is a break-glass role only, requiring MFA, time-limited activation, independent approval, immutable auditing, and automatic expiration.

#### Scope and Enforcement Rules

- Assign PLATFORM_ADMIN with scope_type = PLATFORM and a null or explicit platform scope identifier.
- A platform-scoped role may operate across Brands only for explicitly granted permissions; it does not inherit all Brand-scoped capabilities.
- Require MFA and recent authentication for Brand activation, suspension, revocation, privileged role assignment, service-account creation, and configuration changes.
- Require an independent approver for Brand revocation, privileged administrator assignment, and other high-impact actions.
- Record immutable audit events containing actor, permission, scope, reason, affected object, before/after state, timestamp, and correlation ID.
- Limit cross-Brand access to a documented administrative purpose and minimize exposure of collector personal data.
- Keep secrets, custody credentials, signing keys, and production infrastructure access outside the role and in dedicated secret-management and operational systems.
- Use a separate time-limited break-glass role for emergency recovery rather than expanding the standing PLATFORM_ADMIN grant.

### 5.7 Identity API Deliverables

- Registration API for collector self-registration.
- Login, refresh, logout, and account-status APIs.
- Role assignment and permission administration APIs for privileged users.
- Token introspection or validation support for API Gateway and Platform API modules.
- Identity-to-domain mapping APIs for Collector, Brand Membership, Platform Admin, Support Agent, Compliance User, and Service Account contexts.

Design rule: Identity Service owns authentication, credentials, tokens, roles, and platform identity mapping. It should not own collector profile details, brand governance rules, ADC lifecycle state, wallet operations, or blockchain token state. Those remain owned by the relevant business services.

### 5.8 Acceptance Criteria

- A collector can register, log in, receive a valid token, and access only their own account context.
- A brand user can authenticate and access only resources associated with their assigned brand scope.
- A platform admin can manage brands and identity configuration only through privileged permissions.
- A service account can call internal APIs using service credentials without being treated as a human collector or brand user.
- Unauthorized cross-brand access is denied and written to the audit trail.
- Privileged actions require the expected role, permission, and authentication strength.
- All sensitive identity events are traceable using actor ID, actor type, source service, timestamp, object reference, and correlation ID.

### 5.9 Dependencies and Next Artifacts

This milestone should be completed before implementing brand collection creation, collectible template approval, ADC issuance, vault access, custody wallet creation, or blockchain proof registration. The next implementation artifact should be an Identity API contract and a concrete RBAC permission matrix for the first MVP workflows.

## 6. Technology stack

### 6.1 Stack at a glance

| Layer | Choice | Notes |
|---|---|---|
| Collector web | Next.js / React, TypeScript | Premium, animation-heavy consumer experience; SEO-friendly public pages. |
| Brand and admin portals | Angular, TypeScript | Enterprise workflows, forms, RBAC-aware routing, OAuth2/OIDC. |
| Mobile | Flutter (iOS + Android) | One codebase for Vault browsing, passport verification, push notifications. |
| Backend | Java 27, Spring Boot 4.x, Spring Security, Spring Authorization Server | The versions the build uses. |
| API edge | Spring Cloud Gateway, Amazon API Gateway, or ALB / Kubernetes ingress | Authentication, rate limiting, audit logging, brand API exposure. |
| Transactional data | Amazon Aurora PostgreSQL / Amazon RDS | Strong consistency, JSONB, Spring support. |
| Cache | Amazon ElastiCache for Redis | Sessions and caching. Post-MVP: leaderboards, hot marketplace data. |
| Search | Amazon OpenSearch Service (or Elasticsearch) | Collectible metadata, text search, rarity filtering. Post-MVP: marketplace filtering. |
| Events | Kafka (Amazon MSK) | Minted, Transferred, Listed, Sold, Frozen, Recovered; auditability and event sourcing. Later transport: the MVP starts with an in-process transactional outbox. |
| Blockchain | Polygon + ERC-721 | Low fees, Ethereum compatible, mature NFT ecosystem. |
| Custody | Fireblocks (alternative: BitGo) | HSM-backed, MPC, recovery support. |
| Media | Amazon S3 + CloudFront (or Cloudflare) | Never store media on-chain. |
| Hosting | Amazon EKS, or ECS with Fargate for simpler operations | KEDA / Karpenter for limited-edition drop spikes. |
| Observability | Prometheus, Grafana, Loki, OpenTelemetry (AWS managed variants, X-Ray) | |

The central principle: keep ownership and provenance on-chain, keep collectible content, trading logic, accounts, governance, and recovery workflows off-chain. Brands get independent verification; collectors get a familiar consumer experience.

### 6.2 Frontend

The frontend is split by product experience rather than one framework for every surface. The Collector Portal must feel premium, animated, and collectible-native; the Brand and Admin portals need structured enterprise workflows, forms, role-based access control, approval processes, and operational reliability.

#### Collector Web Portal

- Next.js / React as the primary web stack for the collector-facing experience.
- TypeScript for safe frontend development and shared API contracts.
- Framer Motion for page transitions, card reveals, vault interactions, rarity effects, and micro-interactions.
- GSAP for advanced cinematic animations such as pack opening, reveal sequences, and campaign landing pages.
- Three.js or React Three Fiber for optional 3D card presentation, holographic effects, tilt interactions, and premium collectible showcases. In use (Three.js): the shop shows each pack as a 3D foil booster, one at a time, that can be ripped open as a preview.
- Tailwind CSS or a token-based design system for highly customized, brandable visual design.
- WebSocket or server-sent event support for live drops, ownership updates, limited-edition availability, and future marketplace activity.

Rationale: the Collector Portal is the main visual showcase for TCG companies and collectors. It should support immersive experiences such as animated Vaults, card inspection, rarity effects, pack-opening flows, Digital Passport storytelling, and collectible galleries. React and Next.js provide a stronger ecosystem for animation-heavy consumer experiences than an Angular-only approach.

#### Brand Portal and Admin Portal

- Angular for brand-facing and internal administrative applications.
- TypeScript for consistency with shared contracts and enterprise application structure.
- Angular Material, PrimeNG, or an internal component library for dashboards, tables, forms, approval queues, and operational screens.
- RBAC-aware routing, guards, and component-level authorization for brand-scoped workflows.
- OAuth2/OIDC integration for brand SSO, platform admin login, and privileged operations.
- Form-heavy workflows for brand onboarding, collection creation, collectible template management, media upload, review, approval, and issuance control.

Rationale: Angular remains the right choice for structured enterprise portals where maintainability, forms, dashboard navigation, RBAC, and opinionated architecture matter more than cinematic interaction design.

#### Mobile Application

- Flutter for iOS and Android collector applications.
- Single mobile codebase with strong support for custom visuals, gestures, animations, and card-based interfaces.
- Use Flutter for mobile Vault browsing, collectible detail pages, push notifications, passport verification, and future event-based collector experiences.

#### Shared Design System

- Define shared design tokens for color, typography, spacing, motion, elevation, rarity effects, and brand theming.
- Keep reusable interaction patterns consistent across Collector Web, Mobile, Brand Portal, and Admin Portal.
- Support brand-specific visual skins so each TCG company can express its identity without forking the core application architecture.
- Store artwork, videos, animation assets, 3D models, thumbnails, and high-resolution media in Amazon S3 and deliver them through CloudFront or another CDN.

#### Frontend Recommendation Summary

| Application | Recommended Technology | Reason |
|---|---|---|
| Collector Web Portal | Next.js / React | Best fit for premium visuals, animation-heavy experiences, collectible showcases, pack opening, rarity effects, and SEO-friendly public pages. |
| Brand Portal | Angular | Strong fit for enterprise workflows, forms, dashboards, approvals, RBAC, and brand-scoped administration. |
| Admin Portal | Angular | Strong fit for internal operations, support tools, compliance workflows, audit views, and platform configuration. |
| Mobile App | Flutter | Excellent cross-platform mobile framework for animated collector experiences, custom card interfaces, and iOS/Android delivery from one codebase. |
| Shared Experience Layer | Design tokens, shared assets, motion guidelines, and API contracts | Keeps visual identity, brand theming, motion language, and API usage consistent across all client applications. |

### 6.3 API layer and backend services

**Gateway.** Spring Cloud Gateway, Amazon API Gateway, or an ALB with Kubernetes ingress. Responsibilities: authentication, rate limiting, audit logging, and brand API exposure.

**Backend.** Java 27, Spring Boot 4.x, Spring Security, Spring Authorization Server. The logical services are those in §3.1 (Identity, Collector, Brand, Catalog, ADC, Marketplace, Trading, Blockchain, Custody/Wallet, Notification, Audit). They are modules of one Platform API in the MVP, not independent microservices (§1.3).

### 6.4 Authentication technologies

Spring Authorization Server with OAuth2, OpenID Connect, MFA, and SSO. Supported login methods: email/password, social login, brand SSO, and passkeys (future). Identity detail is in §5.

### 6.5 Data layer

| Store | Holds | Why |
|---|---|---|
| PostgreSQL | Users, catalogs, orders, governance rules. Post-MVP: marketplace listings, trading history | Strong consistency, excellent Spring support, JSONB |
| Redis | Sessions and caching. Post-MVP: leaderboards, hot marketplace data | Low-latency reads |
| OpenSearch / Elasticsearch | Collectible metadata, text search, rarity filtering. Post-MVP: marketplace filtering | Faceted discovery, e.g. Pokémon → Charizard → First Edition → Holographic → Grade 10 |

### 6.6 Blockchain, custody, and storage

- **Polygon** — low fees, mature ecosystem, Ethereum compatibility, broad NFT adoption.
- **ERC-721** — for unique collectibles: one ADC = one token. No upgrade proxy; minter, transfer, burn, reveal and pause roles, with the admin key held by a 2-of-3 multisig and the operator key in a KMS (B-06).
- **Custody** — custodial ownership for most collectors. *Fireblocks:* enterprise-grade, HSM-backed, multi-party computation, recovery support. *BitGo:* large ecosystem, insured custody offerings.
- **Storage** — do not store images on-chain. Amazon S3 holds card artwork, videos, animation assets, and high-resolution media; CloudFront or Cloudflare delivers them globally.

### 6.7 Event streaming

Kafka carries domain events such as *Minted, Transferred, Listed, Sold, Frozen, Recovered*. Benefits: scalability, auditability, event sourcing. The MVP starts with an in-process transactional outbox; Kafka is a later transport behind the same event contracts.

### 6.8 Blockchain Integration Service

A dedicated service responsible for: registering blockchain proof for ADCs, transferring ownership, freezing assets, recovering assets, and monitoring blockchain events. Recommended libraries and providers: Web3j (Java), Alchemy APIs, Infura APIs.

### 6.9 AI and analytics (deferred)

Fake-account detection, fraud detection, and marketplace recommendations, using Amazon Bedrock, Amazon SageMaker, Amazon OpenSearch Service, and AWS Glue / Amazon Redshift for analytics pipelines. Deferred beyond the MVP.

### 6.10 Observability and deployment

- **Observability:** Prometheus, Grafana, Loki, OpenTelemetry. Business metrics to track: ADC issuance rate, transaction failures, marketplace latency, wallet operations, brand activity.
- **Container platform:** Amazon EKS, or Amazon ECS with AWS Fargate. Supporting components: AWS Load Balancer Controller / ALB, cert-manager or AWS Certificate Manager, Amazon Managed Service for Prometheus, Amazon Managed Grafana, and KEDA or EKS Cluster Autoscaler / Karpenter. KEDA or Karpenter is especially useful for spikes such as limited-edition drops.

## 7. Platform continuity and asset portability

### Purpose

The platform is designed to ensure that collector ownership, authenticity verification, and critical asset records remain accessible and recoverable even if the platform operator becomes insolvent, ceases operations, or can no longer maintain the service. The objective is to protect collectors and brands by ensuring that digital assets are not solely dependent on the continued existence of the operating company.

### Design Principles

The continuity model is based on the following principles:
- Collector assets must remain distinct from company assets.
- Ownership and authenticity must be independently verifiable.
- Critical platform data must be recoverable by authorized parties.
- Brands and collectors must be able to export and migrate their assets.
- A defined transition mechanism must exist for successor operators.
- Verification capabilities must survive the loss of commercial platform services.

### Platform Commitments

#### 1. Collector Beneficial Ownership

The platform recognizes collectors as the beneficial owners of their ADCs and associated digital assets.

Commitments
- Collector assets are not treated as company-owned assets.
- Platform terms and custody agreements clearly distinguish customer assets from platform assets.
- Ownership records remain available for export and verification.

#### 2. Segregated Custodial Wallets

Collector assets are maintained using segregated custody structures designed to prevent commingling with operational or treasury assets.

Commitments
- Collector assets are separated from company treasury assets.
- Custody providers must support asset recovery and transfer procedures.
- Custody arrangements must enable migration to a successor operator if required.

#### 3. Blockchain-Based Ownership Proof

Ownership and authenticity are anchored on-chain through blockchain records.

Commitments
- Every ADC is represented by a blockchain token.
- Contract address and token ID remain independently verifiable.
- Ownership can be validated without requiring access to the platform application.
- Blockchain records remain the authoritative proof of issuance and ownership.

#### 4. Immutable Digital Passport Preservation

Digital Passports serve as the long-term authenticity and provenance record for ADCs.

Commitments
- Passport versions are immutable once published.
- Historical passport versions remain preserved.
- Passport integrity is protected through cryptographic hashing.
- Passport exports remain available to collectors and brands.

#### 5. Registry Checkpoint Anchoring

The ADC Registry provides an additional layer of integrity verification.

Commitments
- Registry checkpoints are periodically cryptographically anchored.
- Registry integrity can be independently validated.
- Registry evidence remains exportable and recoverable.

#### 6. Read-Only Verification Survival Mode

The platform shall support a reduced-operational mode that preserves verification capabilities.

Capabilities
- ADC lookup and verification
- Digital Passport viewing
- Ownership verification
- Provenance history access
- Metadata export
- Authenticity proof validation

Commercial functions such as trading, minting, administration, and marketplace operations may cease, but verification capabilities remain available.

#### 7. Data Export and Portability

Collectors and brands retain the ability to export their platform data.

Collector Exports
- Owned ADC inventory
- Ownership records
- Digital Passport information
- Token references
- Provenance records

Brand Exports
- Collections
- Templates
- Registry records
- Issuance history
- Passport records
- Audit evidence

Exports should be provided in documented formats suitable for migration to alternative systems.

#### 8. Brand Step-In Rights

Brands may be granted continuity rights that allow continued operation of their collections.

Commitments
- Contracts may define step-in rights for participating brands.
- Authorized successors may assume responsibility for collection management.
- Collection verification and ownership records remain available during transition.

#### 9. Escrow of Critical Operational Assets

Critical platform materials may be deposited with an independent escrow provider.

Escrow Scope
- Source code
- Smart contract source code
- Infrastructure-as-code
- Deployment procedures
- Database schemas
- Operational runbooks
- Recovery procedures
- Technical documentation

Release Conditions
- Insolvency
- Platform abandonment
- Prolonged inability to provide service
- Other continuity events defined by contract

#### 10. Successor Operator and Migration Framework

The platform shall maintain procedures that support transition to a successor operator.

Commitments
- Recovery documentation is maintained and periodically reviewed.
- Data required to reconstruct verification services is preserved.
- Migration procedures are documented.
- Authorized successor operators can assume responsibility for continuity operations.

### Continuity Guarantee Statement

The platform maintains a continuity framework consisting of independent custody arrangements, blockchain-verifiable ownership records, Digital Passport preservation, registry integrity controls, escrowed operational materials, and asset portability mechanisms. These controls are designed to ensure that collector assets, ownership records, authenticity evidence, and Digital Passports remain accessible, verifiable, and recoverable if the platform operator becomes insolvent or ceases operations.

### Open continuity decisions

The MVP builds the collector and brand exports, a read-only verification mode, public verification and a runbook; escrow, the successor operator and step-in rights are left to contracts (D-10, 2026-12-30). Who decides each parked item, and when, is in [mvp-architecture-validation.md](mvp-architecture-validation.md).

- **TBD-CP-01 (parked until before a public launch):** Select custody provider (e.g., Fireblocks).
- **TBD-CP-02 (parked until before the first paying brand):** Define escrow provider and release conditions.
- **TBD-CP-03 (parked until before a public launch):** Define successor operator governance model.
- **TBD-CP-04 (decided for now, D-14):** Define collector self-custody migration strategy. The draft contract allows releasing one card at a time (§1.5); it is not offered for now and may be enabled later (§1.5, D-14).
- **TBD-CP-05 (decided, D-10):** Long-term metadata storage is object storage only for the MVP. Decentralized storage is looked at again once public passport snapshots exist.
- **TBD-CP-06 (parked until before the first paying brand):** Define brand step-in rights contract template.

## 8. Delivery: MVP capabilities and next artifacts

### 8.1 MVP functional capabilities

- Brand creates a collection.
- Brand uploads collectible metadata and artwork.
- Platform stores media in Amazon S3 and delivers it through Amazon CloudFront.
- Platform stores collectible templates and ADCs in Amazon Aurora PostgreSQL or Amazon RDS.
- Blockchain Service registers the ADC’s blockchain proof on Polygon.
- Custody Service assigns the asset to a collector account using Fireblocks.
- Collector views the collectible in the portal or mobile application.
- Collector verifies authenticity, ownership, and provenance.
- Brand builds a pack; a collector buys it sealed, then opens it or transfers it.

### 8.2 Design deliverables and next implementation artifacts

- Create the high-level domain model diagram.
- Document the internal module boundaries for the Platform API and identify which modules require separate deployment in the MVP.
- Design the main sequence flows: create collection, mint collectible, assign collectible, verify ownership, and transfer ownership.
- Draft the initial database schema for brands, collections, collectible templates, ADCs, digital passports, registry entries, ownership records, and blockchain tokens.
- Define the smart contract interface and decide what is stored on-chain versus off-chain.
- Design the custody model, including account mapping, recovery process, freeze operation, and audit trail.
- Convert the MVP scope into a prioritized implementation backlog.

The immediate next step is to validate the finalized modular design through the domain model, module boundaries, and main sequence diagrams before investing effort in database schemas, API contracts, smart contracts, or infrastructure automation.

## Appendix A: Worked example with mocked data

The following example shows how the domain model can look with mocked business data. The example follows one brand release, one collectible template, one issued ADC, and the related ownership, custody, registry, passport, and blockchain proof records.

### Scenario

The brand launches a digital release called Pokémon 151 Digital Genesis. Inside this release, the brand defines a Charizard Holographic collectible template. The platform issues one ADC from that template, assigns it to a collector, stores the blockchain token in a Fireblocks-managed custodial wallet, and creates the Digital Passport and Registry Entry for verification.

### Mocked Records

| Entity | Mocked Data |
|---|---|
| Brand | brandId: brand-pokemon<br>name: Pokémon<br>licenseStatus: ACTIVE<br>governancePolicyId: gov-pokemon-standard |
| Collection | collectionId: col-pokemon-151-genesis<br>brandId: brand-pokemon<br>name: Pokémon 151 Digital Genesis<br>series: 151<br>releaseStatus: PUBLISHED<br>publishStartDate: 2026-10-01T10:00:00Z |
| Collectible Template | templateId: tpl-charizard-holo-001<br>collectionId: col-pokemon-151-genesis<br>name: Charizard Holographic<br>rarity: LEGENDARY<br>editionSize: 10000<br>mediaAssetId: media-charizard-holo-main<br>publishStatus: PUBLISHED |
| ADC | adcId: adc-charizard-0042<br>templateId: tpl-charizard-holo-001<br>serialNumber: 42<br>assetStatus: ASSIGNED<br>mintStatus: MINTED<br>freezeStatus: NOT_FROZEN<br>recoveryStatus: NONE<br>productName: Authenticated Digital Collectible |

| Entity | Mocked Data |
|---|---|
| Collector | collectorId: collector-assaf-001<br>displayName: Assaf Collector<br>accountStatus: ACTIVE<br>kycStatus: VERIFIED<br>createdAt: 2026-09-15T08:30:00Z |
| Custodial Wallet | walletId: wallet-assaf-fireblocks-001<br>collectorId: collector-assaf-001<br>provider: FIREBLOCKS<br>providerAccountRef: fb-vault-acc-928173<br>walletAddress: 0x7A8D...F42B<br>walletStatus: ACTIVE |
| Ownership Record | ownershipId: own-charizard-0042-current<br>adcId: adc-charizard-0042<br>collectorId: collector-assaf-001<br>walletId: wallet-assaf-fireblocks-001<br>ownershipStatus: ACTIVE<br>acquisitionType: PRIMARY_ISSUANCE<br>validFrom: 2026-10-01T10:05:22Z<br>validTo: null |
| Vault Item | vaultItemId: vaultitem-assaf-charizard-0042<br>collectorId: collector-assaf-001<br>adcId: adc-charizard-0042<br>ownershipId: own-charizard-0042-current<br>displayStatus: VISIBLE<br>favorite: true<br>sortOrder: 1<br>visibility: PRIVATE |
| Blockchain Token | tokenRefId: token-charizard-0042<br>adcId: adc-charizard-0042<br>chain: POLYGON<br>contractAddress: 0xADC151...9B02<br>tokenId: 42<br>ownerWalletAddress: 0x7A8D...F42B<br>mintTxHash: 0x9f2a...81cc<br>tokenStatus: MINTED |
| Blockchain Event | blockchainEventId: bevt-mint-charizard-0042<br>tokenRefId: token-charizard-0042<br>eventType: MINT_CONFIRMED<br>txHash: 0x9f2a...81cc<br>blockNumber: 68123456<br>logIndex: 12<br>toWallet: 0x7A8D...F42B<br>confirmationStatus: CONFIRMED |

| Entity | Mocked Data |
|---|---|
| Digital Passport | passportId: pass-charizard-0042<br>adcId: adc-charizard-0042<br>currentVersion: 1<br>currentPassportHash: sha256:passport-v1-charizard-0042<br>latestSnapshotUri: urn:collectb:passport:pass-charizard-0042:1<br>authenticityStatus: VERIFIED<br>status: ACTIVE |
| Digital Passport Version | passportVersionId: pass-charizard-0042-v1<br>passportId: pass-charizard-0042<br>versionNumber: 1<br>snapshotUri: urn:collectb:passport:pass-charizard-0042:1<br>snapshotHash: sha256:passport-v1-charizard-0042<br>changeReason: INITIAL_ISSUANCE<br>createdAt: 2026-10-01T10:05:30Z |
| Registry Checkpoint | checkpointId: chk-pokemon-151-20261001-001<br>registryEntryId: reg-charizard-0042<br>checkpointType: DAILY_REGISTRY_ROOT<br>rootHash: sha256:root-pokemon-151-20261001<br>includedVersionCount: 1<br>blockchainTxHash: 0xabc1...root<br>createdAt: 2026-10-01T23:59:59Z |
| Registry Entry | registryEntryId: reg-charizard-0042<br>adcId: adc-charizard-0042<br>officialRegistrationStatus: REGISTERED<br>populationNumber: 42<br>editionNumber: 10000<br>authenticityHash: sha256:8f39c2e1adc0042<br>registeredAt: 2026-10-01T10:05:30Z |
| Media Asset | mediaAssetId: media-charizard-holo-main<br>assetType: IMAGE<br>storageUri: s3://adc-media/pokemon-151/charizard/charizard-holo.png<br>cdnUri: https://cdn.collectb.example/pokemon-151/charizard-holo.png<br>checksum: sha256:cc91e8a9charizard |
| Audit Event | auditEventId: audit-issue-charizard-0042<br>actorId: brand-user-pokemon-admin<br>actionType: ADC_ISSUED<br>objectType: ADC<br>objectId: adc-charizard-0042<br>correlationId: corr-issue-20261001-00042<br>createdAt: 2026-10-01T10:05:35Z |
| Settlement Record | settlementId: settle-charizard-0042-primary<br>transactionId: tx-primary-issue-charizard-0042<br>providerRef: internal-primary-issuance<br>paymentStatus: NOT_REQUIRED<br>grossAmount: 0.00<br>feeAmount: 0.00<br>netAmount: 0.00<br>currency: USD<br>settledAt: 2026-10-01T10:05:36Z |

### How the Records Connect

Brand: Pokémon

└── Collection: Pokémon 151 Digital Genesis

└── Collectible Template: Charizard Holographic

└── ADC: Charizard Holographic #0042

├── Collector: Assaf Collector

├── Custodial Wallet: Fireblocks wallet 0x7A8D...F42B

├── Ownership Record: ACTIVE

├── Digital Passport: VERIFIED

├── Registry Entry: REGISTERED population #42 of 10,000

└── Blockchain Token: Polygon ERC-721 tokenId 42

## Appendix B: FAQ

### What guarantee can the platform provide if the company becomes insolvent?

Question: Because I’m building a platform for collectors and brands, what kind of guarantee can I provide my clients that, if my company becomes insolvent in the future, the platform will continue to exist and collectors will not lose access to their assets?

Answer: The platform should not promise that the operating company itself will always exist. Instead, it should provide a legally enforceable and technically executable continuity model that protects collector access, brand verification, ownership proof, and critical platform data if the company becomes insolvent, ceases operations, or can no longer maintain the service.

The recommended guarantee should be framed as a Platform Continuity and Asset Access Guarantee. This guarantee combines legal commitments, independent custody, data escrow, source-code escrow, operational runbooks, blockchain verification, and a predefined transition process. The goal is that collectors and brands can continue to verify ownership and access essential asset records even if the original company can no longer operate the product.
- Independent custody of blockchain assets: Collector-owned tokens should be held either in segregated custodial wallets or in a custody-provider structure that clearly separates client assets from company assets. The custody provider should support recovery, transfer, and export procedures if the platform operator fails.
- Escrow of source code, infrastructure, and operational materials: The platform should deposit current source code, build scripts, infrastructure-as-code, deployment documentation, database schemas, runbooks, and dependency manifests with an independent escrow agent. Release conditions should include insolvency, prolonged service failure, or inability to maintain the platform.
- Escrow of critical platform data: The platform should regularly escrow the data needed to reconstruct ownership, Digital Passports, Registry Entries, wallet mappings, blockchain token references, media metadata, and audit evidence. The escrow should be verified periodically so the deposit is usable and not merely contractual.
- Blockchain-verifiable proof: Each ADC should remain independently verifiable through its contract address, token ID, owner wallet, mint transaction, issuance hash, passport hash, and registry checkpoint hash. This ensures that authenticity and ownership proof do not depend only on the platform database.
- Continuity foundation or trustee option: For stronger enterprise assurance, the platform may define a neutral trustee, foundation, or appointed continuity operator that receives the escrow release and can operate a read-only verification portal or migrate the platform to another operator.
- Collector export and recovery rights: The terms of service should define how collectors can export asset records, transfer tokens to self-custody where supported, or receive continued read-only access to Digital Passports and ownership records during a wind-down event.

In practical terms, the client-facing guarantee should say that the company commits to maintaining independently controlled continuity mechanisms so that, upon a defined failure event, authorized beneficiaries can access the current platform materials, reconstruct the verification service, validate ADC ownership against the blockchain, and preserve collector access to essential asset records. This is stronger and more credible than promising perpetual platform operation because it separates collector protection from the financial survival of the operating company.

Recommended wording: The platform will maintain a legally enforceable continuity framework, including independent custody, verified escrow deposits, blockchain-verifiable ownership proof, and defined transition procedures, so that collector assets, Digital Passports, registry evidence, and ownership records remain accessible or recoverable if the platform operator becomes insolvent or ceases operations.

## Appendix C: Editorial notes and open inconsistencies

### C.1 What changed in this edition

- Grouped the content into eight parts; moved scope, architecture style, and terminology ahead of the technology stack.
- Removed conversational remnants from the source (for example "Based on the vision you've been describing…", "Since you already work heavily with Spring Boot", "Given the maturity of your design, I would also add…").
- Restored the field-level tables for every domain object, the on-chain/off-chain split, supporting objects, and cardinalities. The earlier Markdown conversion (text and top-level tables only) collapsed all of these into one table cell.
- Replaced numbered-list-in-a-table artifacts with real lists, tables, and code blocks; replaced the lifecycle grid with one table; renumbered the identity subsections as §5.x; retitled the "Microservices" heading to reflect the modular-platform decision.
- Collected the recurring principles into §1.4.

### C.2 Inconsistencies found and how they were settled

| # | Topic | Conflict | Resolution (2026-12-08) |
|---|---|---|---|
| 1 | Backend version | Source says Java 21; the current build uses Java 27 and Spring Boot 4.1. | Resolved: the build is authoritative (Java 27, Spring Boot 4.2); the stack sections now say so. |
| 2 | Service vs. module wording | The service catalog reads like separately deployed services; §1.3 says modular monolith. | Resolved: the catalog lists logical modules of one modular monolith; extraction per §1.3. |
| 3 | Events | Source selects Kafka with event sourcing; the MVP review starts with an in-process transactional outbox. | Resolved: outbox first; Kafka is a later transport behind the same event contracts. |
| 4 | ADC state names | Lifecycle table uses `CREATED`/`PENDING_MINT`/`MINTED`; the issuance flow uses `PENDING_ISSUANCE`/`ISSUANCE_FAILED`. | Resolved (D-02): issuance_status, mint_status and asset_status are separate fields. |
| 5 | Collection vs. template states | Collection `releaseStatus` lists `DRAFT, REVIEW, PUBLISHED, PAUSED, RETIRED`; template uses `READY_FOR_REVIEW`. | Resolved: collections use the template states; PAUSED is not part of the set. |
| 6 | Issuable template state | The worked example issues from a template with `publishStatus: APPROVED`; the issuance rule and the MVP review require a *published* template. | Resolved: the example now says PUBLISHED. |
| 7 | Collector status values | Source lists `ACTIVE, SUSPENDED, CLOSED, UNDER_REVIEW`; implemented values differ in detail. | Resolved: the implemented set is ACTIVE, SUSPENDED, CLOSED, UNDER_REVIEW, as in the source. |
| 8 | Issuance step order | §4.1 creates the ADC before validating the collector; the MVP review validates the collector first. | Resolved: eligibility is validated first and re-checked inside the issuance transaction; §4.1 now says so. |
| 9 | Service naming | "Wallet Service" in the original technology section vs. "Custody / Wallet Service" in §3.1. | Resolved: Custody names the context, wallet names the object. |
| 10 | Permission key style | Brand Editor keys are lower-case (`collection:read`); Platform Admin keys are upper-case (`BRAND:READ`). | Resolved: upper-case RESOURCE:ACTION, with TEMPLATE for collectible templates, as in the code. |
| 11 | Who may issue | Brand Editor and Platform Admin both exclude ADC issuance; no BRAND_ADMIN or issuer permission specification exists. | Resolved (D-06, 2026-12-18): the brand-scoped `BRAND_ISSUER` role; see §5.3 and §5.4. |
| 12 | Deferred stores | PostgreSQL/Redis/OpenSearch descriptions already list marketplace, trading, and leaderboards. | Resolved: marketplace, trading and leaderboard uses are marked post-MVP. |
