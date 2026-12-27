"use client";

import { useEffect, useRef, useState } from "react";
import { CollectibleCard } from "./CollectibleCard";
import { SendCard } from "./SendCard";
import { artworkUrl, getProductFacts, type ProductFacts, type VaultItem } from "@/lib/api";
import { itemState } from "@/lib/vault";
import styles from "./ItemDetail.module.css";

const ACQUIRED: Record<string, string> = { ISSUANCE: "Issued", TRANSFER: "Transfer", RECOVERY: "Recovery" };

/** One held item. A panel beside the gallery on wide screens, a screen of its own on a phone. */
export function ItemDetail({
  item,
  accessToken,
  onChanged,
  onClose,
}: {
  item: VaultItem;
  accessToken: string;
  onChanged: () => void;
  onClose: () => void;
}) {
  const [loaded, setLoaded] = useState<{ templateId: string; facts: ProductFacts }>();
  const heading = useRef<HTMLHeadingElement>(null);
  const name = item.templateName ?? "Unnamed item";
  const state = itemState(item);
  // facts of the previously selected item are never shown under this one
  const facts = loaded?.templateId === item.templateId ? loaded.facts : undefined;

  useEffect(() => {
    heading.current?.focus({ preventScroll: true });
  }, [item.adcId]);

  useEffect(() => {
    let current = true;
    getProductFacts(item.templateId, item.brandId).then((facts) => {
      if (current) setLoaded({ templateId: item.templateId, facts });
    });
    return () => {
      current = false;
    };
  }, [item.templateId, item.brandId]);

  useEffect(() => {
    const onKey = (event: KeyboardEvent) => {
      if (event.key === "Escape") onClose();
    };
    window.addEventListener("keydown", onKey);
    return () => window.removeEventListener("keydown", onKey);
  }, [onClose]);

  return (
    <aside className={styles.detail} aria-labelledby="item-name">
      <button className="button" type="button" onClick={onClose}>
        Back to collection
      </button>
      <div className={styles.art}>
        <CollectibleCard
          name={name}
          rarity={item.rarity}
          serial={item.serial}
          editionSize={item.editionSize}
          imageUrl={artworkUrl(item.templateId)}
          notice={state.badge}
        />
      </div>
      <h2 id="item-name" ref={heading} tabIndex={-1}>
        {name}
      </h2>
      <p className={styles.state} data-tone={state.tone}>
        {state.text}
      </p>
      {/* only a settled card can be sent; the rest say why in the line above */}
      {(state.tone === "good" || item.reserved) && (
        <SendCard key={item.adcId} adcId={item.adcId} offered={item.reserved} accessToken={accessToken} onSent={onChanged} />
      )}
      <dl className="details">
        {facts?.brandName && (
          <>
            <dt>Brand</dt>
            <dd>{facts.brandName}</dd>
          </>
        )}
        {facts?.collectionName && (
          <>
            <dt>Collection</dt>
            <dd>{facts.collectionName}</dd>
          </>
        )}
        <dt>Edition</dt>
        <dd>{item.editionSize ? `${item.serial} of ${item.editionSize}` : `No. ${item.serial}`}</dd>
        {item.rarity && (
          <>
            <dt>Rarity</dt>
            <dd>{item.rarity}</dd>
          </>
        )}
        {Object.entries(facts?.traits ?? {}).map(([trait, value]) => (
          <div className={styles.trait} key={trait}>
            <dt>{trait}</dt>
            <dd>{value}</dd>
          </div>
        ))}
        <dt>Acquired</dt>
        <dd>
          {new Date(item.acquiredAt).toLocaleDateString()}
          {ACQUIRED[item.acquisitionType] && ` · ${ACQUIRED[item.acquisitionType]}`}
        </dd>
      </dl>
    </aside>
  );
}
