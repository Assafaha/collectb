# Sending a card and buying one with a bid

Drafted 2026-12-27. **Sending a card is decided and built (TR-01 to TR-07); bids are decided and built with test payments only (TR-09 to TR-13).** Freezing a card (TR-08) is still to be built, and bids stay off in production until the lawyer and the payment provider have answered. The owner answered every choice the same day except 8, which is for the lawyer (see [Decisions for the owner](#decisions-for-the-owner)).

**Screen mock-ups:** [collector-trading.html](collector-trading.html) (open in a browser).

## What it adds

Brands sell packs only, so a collector who misses one card has no way to get it.

1. **Send a card.** A collector gives one card from their collection to another collector, free.
2. **Bid for a card.** A collector names a price for a card. Everyone who owns it gets the bid. When an owner and the buyer agree on a price, the buyer pays and the card moves.

Both need the same thing underneath: reserving and moving a single card. Today only a whole sealed pack can move (PK-33).

**Recommended order: sending first.** It proves the single-card move without money or legal questions. Bids follow.

## Send a card (built)

1. The recipient gives the sender their **collector code**, shown on their Account page.
2. The sender opens the card, chooses Send and enters the code. The card is reserved.
3. The recipient sees it under Offers and accepts or declines. The sender can cancel until then. After 7 days without an answer the card is free again.
4. On accept, ownership moves at once and the blockchain transfer follows.

- **A code, not a search.** There is no list of collectors to browse. The code is random, says nothing about its owner, and can be replaced.
- **An accept step,** because a completed gift cannot be undone and nobody should receive cards they did not want.
- An unknown code and a collector who may not receive cards get the same answer. Attempts and open gifts per sender are limited, and the card is checked before the code.
- Sealed packs keep their existing transfer.

## Bid for a card (built, test payments only)

1. **Bid.** On a card's page in Collections the buyer enters a price and how long the bid stays open (7 days by default). Nothing is charged. The buyer must already meet the age and place rules for buying (PK-63).
2. **Message.** Every collector with a copy they can sell sees the bid under Offers, with a count on Profile. E-mail and push follow when notifications exist (E-08, E-09).
3. **Answer.** An owner picks one exact card and either accepts the price or asks another. They see what they would receive: the price less the payment provider's charge, at cost. The platform and the brand take nothing. They can take the answer back until the buyer goes to pay.
4. **Choose.** The buyer sees each answer's serial number and price and picks one. Now both sides have agreed on the card and the price.
5. **Pay.** The card is reserved for 10 minutes. The platform checks both collectors and the card again, then takes the payment.
6. **Transfer.** Once the payment is confirmed, ownership moves, the bid closes and the seller's proceeds are recorded. The blockchain transfer follows. If the card can no longer move, the buyer is refunded.

There is no free-text chat: a price and a card are enough to agree, and messages would need moderation. A collector cannot answer their own bid.

### What must not leak

- A bid never reaches someone because of a card in a **sealed pack**, since that would reveal what is inside. The list of bids is worked out from the cards a collector can sell at that moment.
- The buyer is **never told how many collectors own the card, or that none do.** With small editions, that would reveal sealed contents too. A bid on any card of the public catalog gets the same reply.
- Neither side sees the other's name or id. This is not full anonymity: a transfer links two wallets on the public chain.
- Answering with a sealed, foreign or unknown card always gives the same "not found".
- An answer whose card cannot be sold any more disappears from the buyer's list without a reason. An answer from before its owner sold the card and got it back does not count.
- The `bid.opened` event holds ids only, and no log or metric counts recipients.

## Which cards can move

A card can be sent or sold only when all of these hold:

- It is in no pack, or its pack is opened.
- It is `ISSUED` and `ACTIVE`, and the collector owns it.
- It is not reserved for another gift or sale.
- Every earlier transfer of the card, and of its pack, is confirmed on the chain. A pack can be opened while its own transfer is still pending; moving one of its cards first would make that transfer fail for ever.
- Its original pack sale was not refunded.

**No waiting time for sales (owner decision, 2026-12-27):** a card can be sold as soon as it can move, with no time limit, and the seller can withdraw the money whenever they want once the sale is complete. Known risk: someone can buy packs with a stolen payment card, sell the cards and withdraw the money before the chargeback arrives; the platform then bears the loss. Revisit this before real payments; the payment provider may also impose its own payout delay.

## Design

### Where things live

| Module | Adds |
|---|---|
| `collectb-adc` | `card_reservation`, `card_transfer` (ownership move and chain progress), `card_gift` |
| `collectb-collector` | The collector code |
| `collectb-market` (new) | `bid`, `bid_answer`, `bid_dismissal` ("Not interested"). No sibling dependencies. |
| `collectb-commerce` | `trade_order`, `seller_payout`. The order stays with the payment, because their states must be saved together. |
| `collectb-platform-api` | Adapters, endpoints, the job that sends single-card transfers to the chain |

### Reservation

One table for both features. A partial unique index allows one `ACTIVE` reservation per card, so a gift and a sale exclude each other and the loser gets a 409. The reservation has no timer of its own: the gift or trade order that made it releases it. The ownership ledger refuses to move or close a card reserved for something else.

`OwnershipStatus.TRANSFER_PENDING` is not used for this. The ledger's rows may only be closed, and its move does not check that status.

### Ownership first, chain follows (owner decision, 2026-12-27)

The earlier rule for a single card was to wait for the chain before changing the owner; only sealed packs moved ownership first. The pack rule now applies here as well: all wallets are the platform's, so the ledger is the authority. The card shows "Confirming" until the chain agrees. A failed chain transfer is retried and never moves ownership back.

The blockchain module can already move one card. The job around it handles packs only, so single cards get their own, on the same pattern.

### States

| Object | States |
|---|---|
| Gift | `OFFERED → ACCEPTED / DECLINED / CANCELLED / EXPIRED` |
| Bid | `OPEN → CONFIRMED → COMPLETED`; `OPEN → WITHDRAWN / EXPIRED`; back to `OPEN` (or `EXPIRED`) if the trade fails |
| Answer | `OFFERED → CHOSEN / WITHDRAWN / CLOSED`; back to `OFFERED` if the trade fails and the card is still free |
| Reservation | `ACTIVE → CONSUMED / RELEASED` |
| Trade order | `RESERVED → PAYMENT_PENDING → PAID → COMPLETED`; the first two `→ EXPIRED / FAILED / CANCELLED`; `PAID → REFUND_PENDING → REFUNDED` |
| Card transfer | `PENDING → SUBMITTED → CONFIRMED / FAILED`; a failed one is retried under a new key |

### When things happen at the same time

Lock order: trade order (its payment is in the same row), the bid, answer or gift, the original purchase order, the pack, the card, the reservation, the open ownership row. Confirming a bid locks the bid and then inserts the trade order. Placing a bid and withdrawing money carry an idempotency key; every other change names one bid, answer or sale and gives the same result when repeated.

| Case | Result |
|---|---|
| A buyer reserves cards and never pays | After 10 unpaid cards in 24 hours, declined payments included, no more can be reserved. |
| Two buyers choose the same card | The first reservation wins. Answers on other bids are hidden when read and checked again on confirm. |
| The card is frozen | Before capture the payment is voided; after capture but before the move the buyer is refunded; after the move only the chain transfer waits. |
| The pack the card came from is refunded | Checked again before the money is taken and before the card moves; the payment is voided or refunded. Its cards leave the lists. |
| The offered card is sold elsewhere | The old answer no longer counts, and the owner may answer the bid with another copy. |
| A collector is suspended | Both are checked again before the money is taken. After that the move finishes, and the seller's proceeds are held. |
| Time runs out while the provider is taking the money | The card stays reserved until the provider gives a final answer, as for packs today. |
| A gift is accepted late | Expiry is checked in the same transaction, so a slow clean-up job cannot let it through. |

### What can be reused in payments

- **As it is:** the payment port, payment attempts, webhook events, settlement records, custody wallets, eligibility checks, the outbox.
- **Kept apart (built, TR-10):** `transaction`, `payment_attempt` and the purchase order describe a brand's pack sale and stay as they are. A sale between collectors has its own `trade_order`, with its one payment in the same row, and its own list of provider reports. `PaymentEventRouter` hands each provider report to the pack purchase or the trade it is about, and reconciliation does the same, so neither raises false alerts about the other.

### API sketch

All under the signed-in collector; no collector id is ever accepted from the caller.

| Endpoint | Purpose |
|---|---|
| `GET /collectors/me/code`, `POST …/code/renew` | Read or replace the collector code |
| `POST /collectors/me/adcs/{adcId}/gift` | Send a card to a code |
| `GET /collectors/me/gifts`, `POST …/{giftId}/accept`, `/decline`, `/cancel` | Follow and answer gifts |
| `POST /collectors/me/bids`, `GET`, `POST …/{bidId}/withdraw` | Place and follow bids |
| `GET /collectors/me/bid-inbox` | Bids for cards I can sell |
| `POST /collectors/me/bid-inbox/{bidId}/answers`, `POST …/answers/{answerId}/withdraw`, `POST …/{bidId}/dismiss` | Answer with a card and price, take it back, or hide the bid |
| `POST /collectors/me/bids/{bidId}/answers/{answerId}/confirm` | Choose an answer; creates the trade order |
| `POST /collectors/me/trades/{tradeId}/pay`, `/cancel`, `GET` | Pay and follow |
| `GET /collectors/me/proceeds`, `POST …/withdraw` | What I earned; take out everything available |

### Portal

- **Collections:** each card gets its own page with "Bid for this card".
- **Profile:** a new **Offers** section holds bids and gifts, both ways, with a count.
- **Card details in My collection:** "Send this card".
- **Account:** the collector code.
- **Checkout:** reused, showing one card in place of a pack.

## Risks to settle before real money

These block **real payments for bids**. Neither blocks sending cards, or building bids on the mock provider.

1. **The payment provider may refuse.** Our research (PK-60) found that Stripe's restricted list names secondary NFT sales, and the planned approach to Stripe says there is no resale at launch. That text must change before anyone sends it.
2. **The law may treat packs differently once cards can be sold.** Random packs whose contents have a cash price look more like gambling in some places, so resale can affect **pack sales** too. Holding money for sellers may need a licence or a provider that does it for us. Both are questions for the lawyer (PK-06).
3. **Chargebacks.** The rule today is to freeze the cards of a disputed sale. A card may by then belong to someone who bought or received it honestly. There is also no chargeback event and no way to freeze a card in the code yet.

Bids stay switched off in production until the lawyer and the provider have answered.

## Decisions for the owner

All answered by the owner on 2026-12-27, except 8.

| # | Question | Answer |
|---|---|---|
| 1 | Does ownership of a single card move first, with the chain following? | **Accepted.** Yes, as for sealed packs |
| 2 | Is resale by bids now in scope? | **Accepted.** Yes, on the mock provider only |
| 3 | What does the platform earn on a sale between collectors, and does the brand get a share? | **Decided: the platform earns nothing,** and the brand gets no share. The payment provider's charge is taken from the seller at cost and shown before they accept |
| 4 | How long after buying a pack can its cards be sold, and when does the seller's money become available? | **Decided:** no waiting time and no time limit for selling; the seller withdraws whenever they want |
| 5 | Can cards from a new pack be **sent** at once? | **Accepted.** Yes; sealed packs already can |
| 6 | If a pack payment is disputed, what happens to a card someone else now owns? | **Accepted.** They keep it and the platform bears the loss. With no earnings from sales (3) nothing offsets it, and with no waiting times (4) it is more likely |
| 7 | Must sellers and gift recipients pass age and place checks? | Recipients only need an active account (**accepted**). Sellers yes (**accepted**) |
| 8 | Who is the seller on the receipt, and who handles tax? | Open. A question for the lawyer, on the legal card PK-06. Not needed for test payments |
| 9 | Limits | **Accepted.** 10 open bids per collector, 10 open gifts and 30 gift offers a day per sender, US dollars only. We also chose: 30 bids a day, prices from $1 to $10,000, and a bid open for 7, 14 or 30 days |

**Sending cards needs only 1, 5 and 7.** Its limits (10 open gifts, 30 offers a day) are values we chose, easy to change.

## Work breakdown

| # | Task | After |
|---|---|---|
| 1 | Record the decisions; correct the transfer flow, PK-05 and PK-60 text | |
| 2 | Card reservation and ledger guard | 1 |
| 3 | Card transfer: ownership move and the unconfirmed-transfer checks | 2 |
| 4 | Job that sends single-card transfers to the chain | 3 |
| 5 | Collector code and Account page | 1 |
| 6 | Gift API | 3, 5; switched on with 4 |
| 7 | Gift screens | 6 |
| 8 | Freeze and unfreeze a card, administrators only, audited | 2 |
| 9 | Bids, answers and the owner's inbox, with leak tests | 2 |
| 10 | Payments for sales between collectors: schema, trade order, event routing, reconciliation | 1 |
| 11 | Confirm, pay, move, refund | 4, 8, 9, 10 |
| 12 | Seller proceeds and mock payout, off in production | 11 |
| 13 | Bid screens | 11, 12 |

Tasks 1 to 7 deliver sending; 8 to 13 deliver bids.
