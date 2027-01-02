"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { Suspense, useCallback, useEffect, useRef, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { Countdown, ErrorOrLoading, Stuck } from "@/components/checkout";
import { EmptyState, Loading } from "@/components/states";
import { ApiError, artworkUrl } from "@/lib/api";
import { OFFERS_CHANGED } from "@/lib/gifts";
import { cancelTrade, cardName, getTrade, payTrade, type Trade } from "@/lib/market";
import { formatPrice } from "@/lib/packs";
import { leaveIfSignedOut, useSession } from "@/lib/useSession";
import styles from "@/components/Market.module.css";

const POLL_MS = 2000;
const STUCK_MS = 8000;

/** `?trade=` is one card another collector sells to this one: pay or give it up, then follow it. */
export default function CardCheckoutPage() {
  return (
    <AppShell current="profile" section="offers">
      <Breadcrumbs
        trail={[
          { label: "Profile", href: "/profile" },
          { label: "Offers", href: "/profile/offers" },
        ]}
        current="Checkout"
      />
      <h1>Checkout</h1>
      <Suspense fallback={<Loading />}>
        <Checkout />
      </Suspense>
    </AppShell>
  );
}

const BACK = "You were not charged. If your bid still has time left, it is open again.";
const ENDED: Partial<Record<Trade["status"], string>> = {
  EXPIRED: `The time to pay ran out, so the card is no longer reserved. ${BACK}`,
  FAILED: `The sale did not go through. ${BACK}`,
  CANCELLED: `You did not buy the card. ${BACK}`,
  REFUND_PENDING: "The card could not be handed over. Your money is being returned.",
  REFUNDED: "The card could not be handed over. Your money was returned.",
};

function Checkout() {
  const token = useSession()?.accessToken;
  const tradeId = useSearchParams().get("trade");
  const router = useRouter();
  const [trade, setTrade] = useState<Trade>();
  const [missing, setMissing] = useState(false);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  const heading = useRef<HTMLHeadingElement>(null);

  const refresh = useCallback(() => {
    if (!token || !tradeId) return;
    getTrade(token, tradeId).then(setTrade, (failure) => {
      if (failure instanceof ApiError && (failure.status === 404 || failure.status === 400)) setMissing(true);
      // otherwise keep what is shown and try again on the next tick
      leaveIfSignedOut(failure, router);
    });
  }, [token, tradeId, router]);

  useEffect(refresh, [refresh]);

  const status = trade?.status;
  // an unfinished sale changes on the server: the payment lands, or the time runs out
  const following = !!status && ["RESERVED", "PAYMENT_PENDING", "PAID", "REFUND_PENDING"].includes(status);
  useEffect(() => {
    if (!following) return;
    const timer = setInterval(refresh, POLL_MS);
    return () => clearInterval(timer);
  }, [following, refresh]);

  // the menu counts a card waiting to be paid for
  useEffect(() => {
    if (status) window.dispatchEvent(new Event(OFFERS_CHANGED));
  }, [status]);

  async function act(action: typeof payTrade) {
    if (!token || !trade) return;
    setBusy(true);
    setError("");
    try {
      setTrade(await action(token, trade.tradeId));
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : "Could not reach the checkout. Try again.");
      refresh();
    } finally {
      setBusy(false);
      // the pressed button may be gone now
      heading.current?.focus();
    }
  }

  if (!tradeId || missing) return <EmptyState title="That purchase was not found." />;
  if (!trade) return token ? <ErrorOrLoading /> : <Loading />;

  const price = formatPrice(trade.priceMinor, trade.currency);
  const ended = ENDED[trade.status];
  return (
    <div className="card">
      {/* eslint-disable-next-line @next/next/no-img-element -- media URLs are signed and short-lived */}
      <img className={styles.art} src={artworkUrl(trade.card.templateId)} alt="" />
      <h2 ref={heading} tabIndex={-1}>
        {cardName(trade.card)}
      </h2>
      <p>
        No. {trade.serial}
        {trade.card.editionSize ? ` of ${trade.card.editionSize}` : ""} · <strong>{price}</strong>
      </p>
      {trade.status === "RESERVED" && (
        <>
          <Countdown until={trade.expiresAt} />
          <p className="muted">Sold by another collector. Once you have paid, the sale is final.</p>
          <p className="muted">Payments are simulated: no money moves.</p>
          <div className="actions">
            <button className="button button--primary" type="button" disabled={busy} onClick={() => act(payTrade)}>
              Pay {price}
            </button>
            <button className="button" type="button" disabled={busy} onClick={() => act(cancelTrade)}>
              Don&apos;t buy this card
            </button>
          </div>
        </>
      )}
      {(trade.status === "PAYMENT_PENDING" || trade.status === "PAID") && <Loading label="Confirming your payment…" />}
      {trade.status === "PAYMENT_PENDING" && (
        <Stuck after={error ? 0 : STUCK_MS}>
          <p className="muted">Taking long? Trying again does not charge twice.</p>
          <div className="actions">
            <button className="button" type="button" disabled={busy} onClick={() => act(payTrade)}>
              Try payment again
            </button>
            <button className="button" type="button" disabled={busy} onClick={() => act(cancelTrade)}>
              Cancel
            </button>
          </div>
        </Stuck>
      )}
      {trade.status === "COMPLETED" && (
        <p role="status">
          The card is yours. <Link href="/profile">Go to My collection</Link>
        </p>
      )}
      {ended && (
        <p role="status">
          {ended} <Link href="/profile/offers">Back to Offers</Link>
        </p>
      )}
      {error && <p role="alert">{error}</p>}
    </div>
  );
}
