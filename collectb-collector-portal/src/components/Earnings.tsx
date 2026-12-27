"use client";

import { useRef } from "react";
import { withdrawProceeds, type Proceeds } from "@/lib/market";
import { formatPrice } from "@/lib/packs";
import type { Run } from "./MarketOffers";

/** What the collector earned by selling cards. Nothing is shown to someone who never sold one. */
export function Earnings({ proceeds, token, busy, run }: { proceeds: Proceeds; token: string; busy?: string; run: Run }) {
  // kept until it worked, so trying again after a lost answer cannot pay twice
  const attempt = useRef<{ after: string; key: string }>(undefined);
  if (proceeds.availableMinor + proceeds.heldMinor === 0 && proceeds.payouts.length === 0) return null;
  const money = (minor: number) => formatPrice(minor, proceeds.currency);

  async function withdraw() {
    // a payout that has arrived since answers the earlier try, so the next one is new
    const after = proceeds.payouts[0]?.payoutId ?? "";
    if (attempt.current?.after !== after) attempt.current = { after, key: crypto.randomUUID() };
    await withdrawProceeds(token, attempt.current.key);
  }

  return (
    <>
      <h2>Money from sales</h2>
      <div className="card">
        <p>
          <strong>{money(proceeds.availableMinor)}</strong> to withdraw
        </p>
        {proceeds.heldMinor > 0 && (
          <p className="muted">{money(proceeds.heldMinor)} is on hold while we check a payment. Contact support if you have questions.</p>
        )}
        <p className="muted">Payments are simulated: no money moves.</p>
        {proceeds.availableMinor > 0 && (
          <button
            className="button button--primary"
            type="button"
            disabled={!!busy}
            onClick={() => run("proceeds", withdraw, `${money(proceeds.availableMinor)} is on its way to you (simulated).`)}
          >
            {busy === "proceeds" ? "Working…" : `Withdraw ${money(proceeds.availableMinor)}`}
          </button>
        )}
        {proceeds.payouts.length > 0 && (
          <ul aria-label="Withdrawals">
            {proceeds.payouts.map((payout) => (
              <li key={payout.payoutId}>
                {money(payout.amountMinor)} <span className="muted">· {new Date(payout.createdAt).toLocaleDateString()}</span>
              </li>
            ))}
          </ul>
        )}
      </div>
    </>
  );
}
