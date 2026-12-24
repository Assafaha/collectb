"use client";

import Link from "next/link";
import { useState } from "react";
import { useRouter } from "next/navigation";
import { ApiError } from "@/lib/api";
import { getCurrentUser } from "@/lib/auth";
import { keepPack, type PublicPack } from "@/lib/packs";
import { rememberPacksPage } from "@/lib/returnTo";
import { checkout, type Order } from "@/lib/shop";

/**
 * The key stays with the tab, so a retry after a lost answer, or Buy again after going back, returns to the same hold
 * instead of holding another pack. Once that order is no longer waiting for payment, a new key holds a new one.
 */
async function holdOrResume(accessToken: string, packDefinitionId: string): Promise<Order> {
  const slot = `checkout-key:${packDefinitionId}`;
  const earlier = sessionStorage.getItem(slot);
  const key = earlier ?? crypto.randomUUID();
  sessionStorage.setItem(slot, key);
  const order = await checkout(accessToken, packDefinitionId, key);
  if (!earlier || order.status === "HELD" || order.status === "PAYMENT_PENDING") return order;
  sessionStorage.removeItem(slot);
  return holdOrResume(accessToken, packDefinitionId);
}

/** Holds a pack and goes to its checkout. A visitor is asked to sign in or create an account
 * first, and is brought back to this page of the list afterwards. */
export function BuyButton({
  pack,
  page = 1,
  onBusy,
}: {
  pack: PublicPack;
  page?: number;
  /** Told while a hold is being made, and until it leads to checkout. */
  onBusy?: (busy: boolean) => void;
}) {
  const { packId: packDefinitionId, name } = pack;
  const router = useRouter();
  const [busy, showBusy] = useState(false);
  const [error, setError] = useState("");
  const [visitor, setVisitor] = useState(false);

  function setBusy(now: boolean) {
    showBusy(now);
    onBusy?.(now);
  }

  async function buy() {
    setBusy(true);
    setError("");
    keepPack(pack);
    try {
      const user = await getCurrentUser();
      if (!user) {
        rememberPacksPage(page);
        setVisitor(true);
        setBusy(false);
        return;
      }
      const order = await holdOrResume(user.access_token, packDefinitionId);
      // checkout leads back to the page of the list that was bought from
      router.push(`/checkout?order=${encodeURIComponent(order.orderId)}${page > 1 ? `&page=${page}` : ""}`);
    } catch (failure) {
      const reason = failure instanceof ApiError ? failure.message : "Could not reach the shop. Try again.";
      // the way back, when the buyer has to fill in their details first
      if (/in Account/.test(reason)) rememberPacksPage(page);
      setError(reason);
      setBusy(false);
    }
  }

  return (
    <>
      <button className="button button--primary" type="button" onClick={buy} disabled={busy} aria-label={`Buy ${name}`}>
        {busy ? "Holding…" : "Buy"}
      </button>
      {error && <p role="alert">{error}</p>}
      {/in Account/.test(error) && <Link href="/profile/account">Open Account</Link>}
      {visitor && (
        <p role="status">
          To buy, <Link href="/sign-in">sign in</Link> or <Link href="/register">create an account</Link>. You will come back
          here.
        </p>
      )}
    </>
  );
}
