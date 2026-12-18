"use client";

import { useState } from "react";
import { useRouter } from "next/navigation";
import { ApiError } from "@/lib/api";
import { getCurrentUser } from "@/lib/auth";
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

/** Holds a pack and goes to its checkout. A visitor who is not signed in is sent to sign in first. */
export function BuyButton({ packDefinitionId, name, page = 1 }: { packDefinitionId: string; name: string; page?: number }) {
  const router = useRouter();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");

  async function buy() {
    setBusy(true);
    setError("");
    try {
      const user = await getCurrentUser();
      if (!user) {
        router.push("/sign-in");
        return;
      }
      const order = await holdOrResume(user.access_token, packDefinitionId);
      // checkout leads back to the page of the list that was bought from
      router.push(`/checkout?order=${encodeURIComponent(order.orderId)}${page > 1 ? `&page=${page}` : ""}`);
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : "Could not reach the shop. Try again.");
      setBusy(false);
    }
  }

  return (
    <>
      <button className="button button--primary" type="button" onClick={buy} disabled={busy} aria-label={`Buy ${name}`}>
        {busy ? "Holding…" : "Buy"}
      </button>
      {error && <p role="alert">{error}</p>}
      {/your profile/.test(error) && <a href="/profile/account">Open your profile</a>}
    </>
  );
}
