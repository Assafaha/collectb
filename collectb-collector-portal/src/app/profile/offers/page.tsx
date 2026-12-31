"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { CollectibleCard } from "@/components/CollectibleCard";
import { Earnings } from "@/components/Earnings";
import { BidsForMyCards, MyAnswers, MyBids, pastOf } from "@/components/MarketOffers";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ApiError, artworkUrl } from "@/lib/api";
import { answerGift, getGifts, OFFERS_CHANGED, type Gift } from "@/lib/gifts";
import { getMarket, getProceeds, type Market, type Proceeds } from "@/lib/market";
import { leaveIfSignedOut, useSession } from "@/lib/useSession";
import styles from "./page.module.css";

type Answer = Parameters<typeof answerGift>[2];

const ENDED: Record<Gift["direction"], Record<string, string>> = {
  INCOMING: { ACCEPTED: "You accepted it", DECLINED: "You declined it", CANCELLED: "The sender took it back", EXPIRED: "It ran out of time" },
  OUTGOING: { ACCEPTED: "Accepted", DECLINED: "Declined, still yours", CANCELLED: "You cancelled it", EXPIRED: "No answer, still yours" },
};

const DONE: Record<Answer, string> = {
  accept: "The card is yours. It is in My collection.",
  decline: "Declined. The sender keeps the card.",
  cancel: "Cancelled. The card stays in your collection.",
};

const nameOf = (gift: Gift) => gift.templateName ?? "Unnamed item";

/** Cards offered to the collector and by them, bids both ways, and the money from sales. */
export default function OffersPage() {
  return (
    <AppShell current="profile" section="offers">
      <Breadcrumbs trail={[{ label: "Profile", href: "/profile" }]} current="Offers" />
      <h1>Offers</h1>
      <Offers />
    </AppShell>
  );
}

function Offers() {
  const token = useSession()?.accessToken;
  const router = useRouter();
  const [gifts, setGifts] = useState<Gift[]>();
  const [market, setMarket] = useState<Market>();
  const [proceeds, setProceeds] = useState<Proceeds>();
  const [marketFailed, setMarketFailed] = useState(false);
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState<string>();
  const [error, setError] = useState("");
  const [done, setDone] = useState("");
  const outcome = useRef<HTMLParagraphElement>(null);

  // the pressed button is gone or far down the page, so the outcome takes the focus and comes into view
  useEffect(() => {
    if (error || done) outcome.current?.focus();
  }, [error, done]);

  const load = useCallback(() => {
    if (!token) return;
    getGifts(token).then(setGifts, (failure) => {
      leaveIfSignedOut(failure, router);
      setFailed(true);
    });
    // the gifts are worth showing without the rest
    Promise.all([getMarket(token), getProceeds(token)]).then(
      ([found, money]) => {
        setMarket(found);
        setProceeds(money);
        setMarketFailed(false);
      },
      () => setMarketFailed(true),
    );
  }, [token, router]);

  useEffect(load, [load]);

  useEffect(() => {
    window.addEventListener("focus", load);
    return () => window.removeEventListener("focus", load);
  }, [load]);

  async function run(id: string, action: () => Promise<unknown>, whenDone: string) {
    setBusy(id);
    setError("");
    setDone("");
    try {
      await action();
      setDone(whenDone);
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : "Could not reach your offers. Try again.");
    } finally {
      setBusy(undefined);
      load();
      window.dispatchEvent(new Event(OFFERS_CHANGED));
    }
  }

  const answer = (gift: Gift, how: Answer) =>
    token && run(gift.giftId, () => answerGift(token, gift.giftId, how), DONE[how]);

  if (!gifts || !token) {
    return failed ? <ErrorState message="Could not load your offers." retryHref="/profile/offers" /> : <Loading />;
  }

  const open = (direction: Gift["direction"]) =>
    gifts.filter((gift) => gift.direction === direction && gift.status === "OFFERED");
  const incoming = open("INCOMING");
  const outgoing = open("OUTGOING");
  const running =
    (market?.inbox.bids.length ?? 0) +
    (market?.bids.filter((bid) => bid.status === "OPEN" || bid.status === "CONFIRMED").length ?? 0) +
    (market?.inbox.answers.filter((own) => own.status === "OFFERED" || own.status === "CHOSEN").length ?? 0);
  const earlier = [
    ...gifts
      .filter((gift) => gift.status !== "OFFERED")
      .map((gift) => ({
        id: gift.giftId,
        text: gift.direction === "INCOMING" ? "Offered to you: " : "Offered by you: ",
        name: `${nameOf(gift)} no. ${gift.serial}`,
        outcome: ENDED[gift.direction][gift.status] ?? "Closed",
        at: gift.endedAt ?? gift.expiresAt,
      })),
    ...pastOf(market),
  ].sort((a, b) => Date.parse(b.at) - Date.parse(a.at));

  return (
    <>
      {error && (
        <p role="alert" ref={outcome} tabIndex={-1}>
          {error}
        </p>
      )}
      {done && (
        <p role="status" ref={outcome} tabIndex={-1}>
          {done}
        </p>
      )}
      {marketFailed && <p role="alert">Could not load your bids. Reload the page to try again.</p>}
      {incoming.length + outgoing.length + running === 0 && !marketFailed && (
        <EmptyState title="No offers waiting">
          <p className="muted">
            To receive a card, give the sender your code from <Link href="/profile/account#collector-code">Account</Link>. To send one, open
            it in <Link href="/profile">My collection</Link>.
            {market && (
              <>
                {" "}
                To buy a single card, find it in <Link href="/collections">Collections</Link> and bid for it.
              </>
            )}
          </p>
        </EmptyState>
      )}
      {incoming.length > 0 && (
        <>
          <h2>Free cards sent to you</h2>
          <p className="muted">Accept the ones you want.</p>
          <ul className={styles.list}>
            {incoming.map((gift) => (
              <Offer key={gift.giftId} gift={gift}>
                <button className="button button--primary" type="button" disabled={!!busy} aria-label={`Accept ${nameOf(gift)}`} onClick={() => answer(gift, "accept")}>
                  {busy === gift.giftId ? "Working…" : "Accept"}
                </button>
                <button className="button" type="button" disabled={!!busy} aria-label={`Decline ${nameOf(gift)}`} onClick={() => answer(gift, "decline")}>
                  Decline
                </button>
              </Offer>
            ))}
          </ul>
        </>
      )}
      {market && (
        <>
          <MyBids market={market} token={token} busy={busy} run={run} />
          <BidsForMyCards market={market} token={token} busy={busy} run={run} />
          <MyAnswers market={market} token={token} busy={busy} run={run} />
        </>
      )}
      {outgoing.length > 0 && (
        <>
          <h2>Cards you are sending</h2>
          <p className="muted">They are free for the other collector. They stay yours until the other collector accepts.</p>
          <ul className={styles.list}>
            {outgoing.map((gift) => (
              <Offer key={gift.giftId} gift={gift}>
                <button className="button" type="button" disabled={!!busy} aria-label={`Cancel the offer of ${nameOf(gift)}`} onClick={() => answer(gift, "cancel")}>
                  {busy === gift.giftId ? "Working…" : "Cancel offer"}
                </button>
              </Offer>
            ))}
          </ul>
        </>
      )}
      {proceeds && <Earnings proceeds={proceeds} token={token} busy={busy} run={run} />}
      {earlier.length > 0 && (
        <>
          <h2>Earlier</h2>
          <ul className={styles.earlier}>
            {earlier.map((item) => (
              <li key={item.id}>
                {item.text}
                <strong>{item.name}</strong>{" "}
                <span className="muted">
                  · {item.outcome} · {new Date(item.at).toLocaleDateString()}
                </span>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}

function Offer({ gift, children }: { gift: Gift; children: React.ReactNode }) {
  return (
    <li className={`card ${styles.offer}`}>
      <CollectibleCard name={nameOf(gift)} rarity={gift.rarity} serial={gift.serial} editionSize={gift.editionSize} imageUrl={artworkUrl(gift.templateId)} />
      <div>
        <h3>{nameOf(gift)}</h3>
        <p>{gift.editionSize ? `${gift.serial} of ${gift.editionSize}` : `No. ${gift.serial}`}</p>
        <p className="muted">Open until {new Date(gift.expiresAt).toLocaleDateString()}</p>
        <div className={styles.actions}>{children}</div>
      </div>
    </li>
  );
}
