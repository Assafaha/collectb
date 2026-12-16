"use client";

import Link from "next/link";
import { useEffect, useState } from "react";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ThemeToggle } from "@/components/ThemeToggle";
import { formatOdds, formatPrice, getPacks, type PublicPack } from "@/lib/packs";
import { BuyButton } from "./BuyButton";
import styles from "./page.module.css";

/** The packs on sale, readable signed out. Buying needs a collector account. */
export default function Packs() {
  const [packs, setPacks] = useState<PublicPack[]>();
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    getPacks().then(setPacks, () => setFailed(true));
  }, []);

  return (
    <main className="container page">
      <header className={styles.header}>
        <Link href="/">Collectb</Link>
        <ThemeToggle />
      </header>
      <h1>Packs</h1>
      <p className="muted">
        Payments are simulated: no money moves. Within a rarity, every card still in stock is equally likely, and no card appears
        twice in one pack.
      </p>

      {failed && <ErrorState message="Could not load the packs." retryHref="/packs" />}
      {!failed && !packs && <Loading />}
      {packs?.length === 0 && <EmptyState title="No packs on sale right now" />}

      <ul className={styles.list}>
        {packs?.map((pack) => (
          <li key={pack.packId} className="card">
            <h2>{pack.name}</h2>
            <p className="muted">
              {pack.brandName} · {pack.collectionName}
            </p>
            <p>
              <strong>{formatPrice(pack.priceMinor, pack.currency)}</strong> · {pack.cardCount}{" "}
              {pack.cardCount === 1 ? "card" : "cards"}
            </p>
            {pack.saleEndsAt && (
              <p className="muted">On sale until {new Date(pack.saleEndsAt).toLocaleDateString("en-US")}</p>
            )}
            <h3>Odds</h3>
            <ul>
              {pack.slots.map((slot, index) => (
                <li key={index}>
                  {slot.cards} × {slot.odds.map((o) => `${o.rarity} ${formatOdds(o.weightBp)}`).join(", ")}
                </li>
              ))}
            </ul>
            <BuyButton packDefinitionId={pack.packId} name={pack.name} />
          </li>
        ))}
      </ul>
    </main>
  );
}
