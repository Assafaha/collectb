"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { CollectibleCard } from "@/components/CollectibleCard";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ApiError, artworkUrl } from "@/lib/api";
import { answerGift, getGifts, OFFERS_CHANGED, type Gift } from "@/lib/gifts";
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

/** Cards offered to the collector, and the ones they offered to others. */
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
  const [failed, setFailed] = useState(false);
  const [busy, setBusy] = useState<string>();
  const [error, setError] = useState("");
  const [done, setDone] = useState("");

  const load = useCallback(() => {
    if (!token) return;
    getGifts(token).then(setGifts, (failure) => {
      leaveIfSignedOut(failure, router);
      setFailed(true);
    });
  }, [token, router]);

  useEffect(load, [load]);

  useEffect(() => {
    window.addEventListener("focus", load);
    return () => window.removeEventListener("focus", load);
  }, [load]);

  async function answer(gift: Gift, how: Answer) {
    if (!token) return;
    setBusy(gift.giftId);
    setError("");
    setDone("");
    try {
      await answerGift(token, gift.giftId, how);
      setDone(DONE[how]);
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : "Could not reach your offers. Try again.");
    } finally {
      setBusy(undefined);
      load();
      window.dispatchEvent(new Event(OFFERS_CHANGED));
    }
  }

  if (!gifts) {
    return failed ? <ErrorState message="Could not load your offers." retryHref="/profile/offers" /> : <Loading />;
  }

  const open = (direction: Gift["direction"]) =>
    gifts.filter((gift) => gift.direction === direction && gift.status === "OFFERED");
  const incoming = open("INCOMING");
  const outgoing = open("OUTGOING");
  const earlier = gifts.filter((gift) => gift.status !== "OFFERED");

  return (
    <>
      {error && <p role="alert">{error}</p>}
      {done && <p role="status">{done}</p>}
      {incoming.length + outgoing.length === 0 && (
        <EmptyState title="No offers waiting">
          <p className="muted">
            To receive a card, give the sender your code from <Link href="/profile/account#collector-code">Account</Link>. To send one, open
            it in <Link href="/profile">My collection</Link>.
          </p>
        </EmptyState>
      )}
      {incoming.length > 0 && (
        <>
          <h2>Offered to you</h2>
          <p className="muted">These cards are free. Accept the ones you want.</p>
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
      {outgoing.length > 0 && (
        <>
          <h2>Waiting for an answer</h2>
          <p className="muted">Cards you offered. They stay yours until the other collector accepts.</p>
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
      {earlier.length > 0 && (
        <>
          <h2>Earlier</h2>
          <ul className={styles.earlier}>
            {earlier.map((gift) => (
              <li key={gift.giftId}>
                {gift.direction === "INCOMING" ? "Offered to you: " : "Offered by you: "}
                <strong>{nameOf(gift)}</strong> no. {gift.serial}{" "}
                <span className="muted">
                  · {ENDED[gift.direction][gift.status] ?? "Closed"} · {new Date(gift.endedAt ?? gift.expiresAt).toLocaleDateString()}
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
