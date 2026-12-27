"use client";

import { useRouter } from "next/navigation";
import { useId, useState } from "react";
import { artworkUrl } from "@/lib/api";
import {
  answerBid,
  cardName,
  chargeOn,
  chooseAnswer,
  dismissBid,
  parsePrice,
  withdrawAnswer,
  withdrawBid,
  type Bid,
  type CardFacts,
  type ChargeRate,
  type IncomingBid,
  type Market,
  type OwnAnswer,
} from "@/lib/market";
import { formatPrice } from "@/lib/packs";
import offers from "@/app/profile/offers/page.module.css";
import styles from "./Market.module.css";

/** Runs one change, tells the collector how it went and reloads. */
export type Run = (id: string, action: () => Promise<unknown>, done: string) => void;

interface Props {
  market: Market;
  token: string;
  busy?: string;
  run: Run;
}

const until = (date: string) => new Date(date).toLocaleDateString();

/** Bids others made for cards this collector can sell. */
export function BidsForMyCards({ market, token, busy, run }: Props) {
  if (market.inbox.bids.length === 0) return null;
  return (
    <>
      <h2>Bids for your cards</h2>
      <p className="muted">
        Another collector wants to buy a card you own. If you offer yours, they decide whether to buy it. The card stays yours
        until they have paid.
      </p>
      <ul className={offers.list}>
        {market.inbox.bids.map((bid) => (
          <BidToAnswer key={bid.bidId} bid={bid} rate={market.inbox} token={token} busy={busy} run={run} />
        ))}
      </ul>
    </>
  );
}

function BidToAnswer({ bid, rate, token, busy, run }: { bid: IncomingBid; rate: ChargeRate } & Omit<Props, "market">) {
  const [adcId, setAdcId] = useState(bid.cards[0].adcId);
  const [asking, setAsking] = useState(false);
  const [typed, setTyped] = useState("");
  const [refused, setRefused] = useState(false);
  const [hiding, setHiding] = useState(false);
  const hint = useId();
  // the list is read again now and then, and the picked card may have gone
  const picked = bid.cards.find((card) => card.adcId === adcId) ?? bid.cards[0];
  const priceMinor = asking ? parsePrice(typed) : bid.priceMinor;
  const enough = priceMinor !== undefined && priceMinor >= bid.priceMinor;
  const charge = enough ? chargeOn(priceMinor, rate) : 0;
  const money = (minor: number) => formatPrice(minor, bid.currency);
  const name = cardName(bid.card);

  return (
    <Row
      card={bid.card}
      facts={
        <>
          <p>
            Bid: <strong>{money(bid.priceMinor)}</strong>
          </p>
          <p className="muted">Open until {until(bid.expiresAt)}</p>
        </>
      }
    >
      <form
        className={`form ${styles.answer}`}
        aria-label={`Answer the bid for ${name}`}
        onSubmit={(event) => {
          event.preventDefault();
          setRefused(!enough);
          if (!enough) return;
          run(bid.bidId, () => answerBid(token, bid.bidId, picked.adcId, priceMinor, priceMinor - charge), "Offered. If the buyer chooses your card, it is sold once they have paid.");
        }}
      >
        {bid.cards.length > 1 ? (
          <label>
            Which one would you sell?
            <select value={picked.adcId} onChange={(e) => setAdcId(e.target.value)}>
              {bid.cards.map((card) => (
                <option key={card.adcId} value={card.adcId}>
                  No. {card.serial}
                </option>
              ))}
            </select>
          </label>
        ) : (
          <p>Your card: no. {picked.serial}</p>
        )}
        {asking && (
          <label>
            Your price in US dollars
            <input inputMode="decimal" autoComplete="off" value={typed} onChange={(e) => setTyped(e.target.value)} autoFocus aria-invalid={refused && !enough} aria-describedby={hint} />
          </label>
        )}
        {asking && (
          <p id={hint} className={refused && !enough ? styles.error : "muted"} role={refused && !enough ? "alert" : undefined}>
            {money(bid.priceMinor)} or more, up to $10,000.
          </p>
        )}
        {enough && (
          <dl className={styles.sums}>
            <dt>Price</dt>
            <dd>{money(priceMinor)}</dd>
            <dt>Card payment charge</dt>
            <dd>−{money(charge)}</dd>
            <dt className={styles.total}>You receive</dt>
            <dd className={styles.total}>{money(priceMinor - charge)}</dd>
          </dl>
        )}
        <button className="button button--primary" type="submit" disabled={!!busy}>
          {busy === bid.bidId ? "Working…" : enough ? `Offer no. ${picked.serial} for ${money(priceMinor)}` : "Offer your card"}
        </button>
        <button className="button" type="button" disabled={!!busy} onClick={() => setAsking(!asking)}>
          {asking ? `Accept ${money(bid.priceMinor)} instead` : "Ask for more"}
        </button>
        {hiding ? (
          <p>
            Hide this bid? You cannot bring it back.{" "}
            <button
              className={styles.quiet}
              type="button"
              autoFocus
              disabled={!!busy}
              onClick={() => run(bid.bidId, () => dismissBid(token, bid.bidId), "The bid is hidden. The buyer is not told.")}
            >
              Hide
            </button>{" "}
            <button className={styles.quiet} type="button" onClick={() => setHiding(false)}>
              Keep
            </button>
          </p>
        ) : (
          <button
            className={styles.quiet}
            type="button"
            disabled={!!busy}
            aria-label={`Not interested in the bid for ${name}`}
            onClick={() => setHiding(true)}
          >
            Not interested
          </button>
        )}
      </form>
    </Row>
  );
}

/** Bids this collector made that are still running, with the cards offered for each. */
export function MyBids({ market, token, busy, run }: Props) {
  const router = useRouter();
  const running = market.bids.filter((bid) => bid.status === "OPEN" || bid.status === "CONFIRMED")
    // a card that waits to be paid for comes first: its time is running
    .sort((a, b) => Number(b.status === "CONFIRMED") - Number(a.status === "CONFIRMED"));
  if (running.length === 0) return null;

  const pay = (tradeId: string) => router.push(`/checkout/card?trade=${tradeId}`);
  return (
    <>
      <h2>Your bids</h2>
      <ul className={offers.list}>
        {running.map((bid) => (
          <Row
            key={bid.bidId}
            card={bid.card}
            facts={
              <p>
                You bid <strong>{formatPrice(bid.priceMinor, bid.currency)}</strong>
              </p>
            }
          >
            {bid.status === "CONFIRMED" ? (
              <>
                <p className="muted">You chose no. {bid.answers[0]?.serial}. It is reserved for you while you pay.</p>
                <div className={offers.actions}>
                  <button className="button button--primary" type="button" onClick={() => pay(bid.tradeId!)}>
                    Go to payment
                  </button>
                </div>
              </>
            ) : (
              <>
                <p className="muted">
                  {bid.answers.length === 0 ? "No cards offered yet. " : "Buy reserves a card for 10 minutes while you pay. You are not charged before that. "}
                  Open until {until(bid.expiresAt)}
                </p>
                {bid.answers.length > 0 && (
                  <ul className={styles.answers} aria-label={`Cards offered for ${cardName(bid.card)}`}>
                    {bid.answers.map((answer) => (
                      <li key={answer.answerId}>
                        <span>
                          No. {answer.serial} · <strong>{formatPrice(answer.priceMinor, bid.currency)}</strong>
                          {answer.priceMinor > bid.priceMinor && <span className="muted"> · more than your bid</span>}
                        </span>
                        <button
                          className="button button--primary"
                          type="button"
                          disabled={!!busy}
                          aria-label={`Buy no. ${answer.serial} for ${formatPrice(answer.priceMinor, bid.currency)}`}
                          onClick={() =>
                            run(bid.bidId, async () => pay((await chooseAnswer(token, bid.bidId, answer.answerId)).tradeId), "Reserved for you.")
                          }
                        >
                          {busy === bid.bidId ? "Working…" : "Buy"}
                        </button>
                      </li>
                    ))}
                  </ul>
                )}
                <div className={offers.actions}>
                  <button
                    className="button"
                    type="button"
                    disabled={!!busy}
                    aria-label={`Withdraw your bid for ${cardName(bid.card)}`}
                    onClick={() => run(bid.bidId, () => withdrawBid(token, bid.bidId), "Your bid is withdrawn.")}
                  >
                    Withdraw bid
                  </button>
                </div>
              </>
            )}
          </Row>
        ))}
      </ul>
    </>
  );
}

/** Cards this collector offered to a bidder who has not bought yet. */
export function MyAnswers({ market, token, busy, run }: Props) {
  const standing = market.inbox.answers.filter((answer) => answer.status === "OFFERED" || answer.status === "CHOSEN");
  if (standing.length === 0) return null;
  return (
    <>
      <h2>Cards you offered to sell</h2>
      <ul className={offers.list}>
        {standing.map((answer) => (
          <Row key={answer.answerId} card={answer.card}>
            <p>
              No. {answer.serial} for <strong>{formatPrice(answer.priceMinor, answer.currency)}</strong>
            </p>
            <p className="muted">You receive {formatPrice(answer.proceedsMinor, answer.currency)}</p>
            {answer.status === "CHOSEN" ? (
              <p>The buyer chose your card and is paying.</p>
            ) : (
              <>
                <p className="muted">
                  {answer.available
                    ? "Waiting for the buyer."
                    : "The buyer cannot see this, because you cannot sell this card now."}
                </p>
                <div className={offers.actions}>
                  <button
                    className="button"
                    type="button"
                    disabled={!!busy}
                    aria-label={`Take back ${cardName(answer.card)}`}
                    onClick={() => run(answer.answerId, () => withdrawAnswer(token, answer.answerId), "Taken back. The card is not for sale.")}
                  >
                    {busy === answer.answerId ? "Working…" : "Take back"}
                  </button>
                </div>
              </>
            )}
          </Row>
        ))}
      </ul>
    </>
  );
}

const BID_ENDED: Partial<Record<Bid["status"], string>> = {
  COMPLETED: "Bought",
  WITHDRAWN: "You withdrew it",
  EXPIRED: "It ran out of time",
};
const ANSWER_ENDED: Partial<Record<OwnAnswer["status"], string>> = {
  SOLD: "Sold",
  WITHDRAWN: "You took it back",
  CLOSED: "The bid closed",
};

export interface PastItem {
  id: string;
  text: string;
  name: string;
  outcome: string;
  at: string;
}

/** Bids and answers that are over, for the list of earlier offers. */
export function pastOf(market: Market | undefined): PastItem[] {
  if (!market) return [];
  const bids = market.bids
    .filter((bid) => BID_ENDED[bid.status])
    .map((bid) => ({
      id: bid.bidId,
      text: "Your bid: ",
      name: cardName(bid.card),
      outcome: `${BID_ENDED[bid.status]}, ${formatPrice(bid.answers[0]?.priceMinor ?? bid.priceMinor, bid.currency)}`,
      at: bid.endedAt ?? bid.expiresAt,
    }));
  const answers = market.inbox.answers
    .filter((answer) => ANSWER_ENDED[answer.status])
    .map((answer) => ({
      id: answer.answerId,
      text: "For sale by you: ",
      name: `${cardName(answer.card)} no. ${answer.serial}`,
      outcome: `${ANSWER_ENDED[answer.status]}, ${formatPrice(answer.priceMinor, answer.currency)}`,
      at: answer.endedAt ?? answer.createdAt,
    }));
  return [...bids, ...answers];
}

/** The facts stand beside the artwork; a form or a list of choices gets the whole width below it. */
function Row({ card, facts, children }: { card: CardFacts; facts?: React.ReactNode; children?: React.ReactNode }) {
  return (
    <li className={`card ${offers.offer}`}>
      {/* eslint-disable-next-line @next/next/no-img-element -- media URLs are signed and short-lived */}
      <img className={styles.art} src={artworkUrl(card.templateId)} alt="" loading="lazy" />
      <div>
        <h3>{cardName(card)}</h3>
        <p className="muted">{[card.rarity, card.editionSize && `edition of ${card.editionSize}`].filter(Boolean).join(" · ")}</p>
        {facts}
      </div>
      {children && <div className={styles.below}>{children}</div>}
    </li>
  );
}
