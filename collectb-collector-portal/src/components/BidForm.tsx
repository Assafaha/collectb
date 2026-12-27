"use client";

import Link from "next/link";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import { getCurrentUser } from "@/lib/auth";
import { OFFERS_CHANGED } from "@/lib/gifts";
import { BID_DAYS, getMyBids, isBiddingOpen, parsePrice, placeBid, type Bid } from "@/lib/market";
import { formatPrice } from "@/lib/packs";
import styles from "./Market.module.css";

/** Names a price for any copy of a card. Shows nothing where bidding is switched off. */
export function BidForm({ templateId }: { templateId: string }) {
  const [token, setToken] = useState<string | null>();
  const [bids, setBids] = useState<Bid[]>();
  const [failed, setFailed] = useState(false);
  const [invite, setInvite] = useState(false);
  const [price, setPrice] = useState("");
  const [days, setDays] = useState(BID_DAYS[0]);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [placed, setPlaced] = useState<Bid>();
  const done = useRef<HTMLParagraphElement>(null);
  // one key per price and time, so trying again after a lost answer cannot make a second bid
  const attempt = useRef<{ what: string; key: string }>(undefined);

  useEffect(() => {
    getCurrentUser().then(
      (user) => {
        setToken(user?.access_token ?? null);
        if (user) getMyBids(user.access_token).then(setBids, () => setFailed(true));
        else isBiddingOpen().then(setInvite, () => {});
      },
      () => setToken(null),
    );
  }, []);

  useEffect(() => {
    if (placed) done.current?.focus();
  }, [placed]);

  async function submit(event: FormEvent) {
    event.preventDefault();
    const priceMinor = parsePrice(price);
    if (!token) return;
    if (!priceMinor) {
      setError("Enter a price between $1 and $10,000.");
      return;
    }
    const what = `${priceMinor}:${days}`;
    if (attempt.current?.what !== what) attempt.current = { what, key: crypto.randomUUID() };
    setBusy(true);
    setError("");
    try {
      const bid = await placeBid(token, templateId, priceMinor, days, attempt.current.key);
      attempt.current = undefined;
      setPlaced(bid);
      setPrice("");
      setBids((earlier) => [bid, ...(earlier ?? [])]);
      window.dispatchEvent(new Event(OFFERS_CHANGED));
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : "Could not place the bid. Try again.");
    } finally {
      setBusy(false);
    }
  }

  if (token === null) {
    return !invite ? null : (
      <p>
        To bid for this card, <Link href="/sign-in">sign in</Link> or <Link href="/register">create an account</Link>, then open
        it again.
      </p>
    );
  }
  if (failed) return <p role="alert">Could not load your bids. Reload the page to bid for this card.</p>;
  if (!token || !bids) return null;

  const mine = bids.filter((bid) => bid.card.templateId === templateId && (bid.status === "OPEN" || bid.status === "CONFIRMED"));
  return (
    <section className="card" aria-labelledby="bid-title">
      <h2 id="bid-title" className={styles.title}>
        Bid for this card
      </h2>
      <p className="muted">
        Collectors who own it can offer you theirs. You see each card&apos;s number and price, choose one, and pay only then.
        We cannot tell you whether anyone has one to sell. You can withdraw your bid until you choose a card.
      </p>
      {placed && (
        <p role="status" ref={done} tabIndex={-1}>
          Your bid of {formatPrice(placed.priceMinor, placed.currency)} is open until{" "}
          {new Date(placed.expiresAt).toLocaleDateString()}. When a collector offers you a card, a number appears next to Profile.
        </p>
      )}
      {mine.length > 0 && (
        <p>
          You have {mine.length === 1 ? "a bid" : `${mine.length} bids`} for this card:{" "}
          {mine.map((bid) => formatPrice(bid.priceMinor, bid.currency)).join(", ")}.{" "}
          <Link href="/profile/offers">See it in Offers</Link>. To change your price, withdraw it there and bid again.
        </p>
      )}
      <form className="form" onSubmit={submit} aria-label="Bid for this card">
        <label>
          Your price in US dollars ($1 to $10,000)
          <input
            name="price"
            inputMode="decimal"
            autoComplete="off"
            value={price}
            onChange={(e) => setPrice(e.target.value)}
            aria-invalid={!!error}
            aria-describedby={error ? "bid-error" : undefined}
            required
          />
        </label>
        <label>
          Keep it open for
          <select name="days" value={days} onChange={(e) => setDays(Number(e.target.value))}>
            {BID_DAYS.map((count) => (
              <option key={count} value={count}>
                {count} days
              </option>
            ))}
          </select>
        </label>
        {error && (
          <p id="bid-error" className={styles.error} role="alert">
            {error}
          </p>
        )}
        <button className="button button--primary" type="submit" disabled={busy}>
          {busy ? "Placing…" : "Place bid"}
        </button>
      </form>
    </section>
  );
}
