import Link from "next/link";
import type { ReactNode } from "react";
import { cardsLabel, formatOdds, type PublicPack } from "@/lib/packs";

/** What a pack is: its set, how many cards, when it goes off sale and the odds. Shown where it is chosen and paid for. */
export function PackContents({
  pack,
  price,
  linked = true,
  children,
}: {
  pack: PublicPack;
  price?: string;
  linked?: boolean;
  /** What can be done with the pack, right under its price. */
  children?: ReactNode;
}) {
  return (
    <>
      <p className="muted">
        {pack.brandName} ·{" "}
        {/* an API that does not send the id yet gets the name alone */}
        {linked && pack.collectionId ? (
          <Link href={`/collections/${pack.collectionId}`}>{pack.collectionName}</Link>
        ) : (
          pack.collectionName
        )}
      </p>
      <p>
        {price && (
          <>
            <strong>{price}</strong> ·{" "}
          </>
        )}
        {cardsLabel(pack.cardCount)}
      </p>
      {pack.saleEndsAt && <p className="muted">On sale until {new Date(pack.saleEndsAt).toLocaleDateString("en-US")}</p>}
      {children}
      <h3>Odds</h3>
      <ul>
        {pack.slots.map((slot, index) => (
          <li key={index}>
            {slot.cards} × {slot.odds.map((o) => `${o.rarity} ${formatOdds(o.weightBp)}`).join(", ")}
          </li>
        ))}
      </ul>
    </>
  );
}
