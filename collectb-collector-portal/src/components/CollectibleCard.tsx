"use client";

import { useState, type PointerEvent } from "react";
import { rarityTier } from "@/lib/vault";
import styles from "./CollectibleCard.module.css";

export interface CollectibleCardProps {
  name: string;
  /** Free text in the catalog today; see rarityTier for the names that get their own frame. */
  rarity?: string | null;
  serial: number;
  editionSize?: number | null;
  imageUrl?: string;
  /** Anything short of a normal issued item ("Confirming", "Frozen"): shown on the card, which is also dimmed. */
  notice?: string;
}

const TILT_DEGREES = 14;

/** Tilts towards the pointer and moves the foil with it. Not for touch, which is scrolling, or reduced motion. */
function tilt(event: PointerEvent<HTMLElement>) {
  if (event.pointerType === "touch" || window.matchMedia?.("(prefers-reduced-motion: reduce)").matches) return;
  const card = event.currentTarget;
  const box = card.getBoundingClientRect();
  const x = (event.clientX - box.left) / box.width;
  const y = (event.clientY - box.top) / box.height;
  card.style.setProperty("--tilt-x", `${(0.5 - y) * TILT_DEGREES}deg`);
  card.style.setProperty("--tilt-y", `${(x - 0.5) * TILT_DEGREES}deg`);
  card.style.setProperty("--foil-x", `${x * 100}%`);
  card.style.setProperty("--foil-y", `${y * 100}%`);
}

function level(event: PointerEvent<HTMLElement>) {
  for (const property of ["--tilt-x", "--tilt-y", "--foil-x", "--foil-y"]) {
    event.currentTarget.style.removeProperty(property);
  }
}

export function CollectibleCard({ name, rarity, serial, editionSize, imageUrl, notice }: CollectibleCardProps) {
  const [failedUrl, setFailedUrl] = useState<string>();
  const edition = editionSize ? `${serial} / ${editionSize}` : `No. ${serial}`;
  return (
    <figure
      className={`${styles.card} ${notice ? styles.dimmed : ""}`}
      data-rarity={rarityTier(rarity)}
      onPointerMove={tilt}
      onPointerLeave={level}
    >
      {imageUrl && imageUrl !== failedUrl ? (
        // eslint-disable-next-line @next/next/no-img-element -- media URLs are signed and short-lived, not optimisable
        <img className={styles.art} src={imageUrl} alt="" loading="lazy" onError={() => setFailedUrl(imageUrl)} />
      ) : (
        <span className={styles.placeholder} aria-hidden="true">
          {name.charAt(0)}
        </span>
      )}
      <span className={styles.foil} aria-hidden="true" />
      {notice && <span className={styles.badge}>{notice}</span>}
      <figcaption className={styles.caption}>
        <strong>{name}</strong>
        {rarity ? `${rarity} · ${edition}` : edition}
      </figcaption>
    </figure>
  );
}

/** Two columns on a phone, more as the screen widens. */
export function CollectibleGrid({ children }: { children: React.ReactNode }) {
  return <div className={styles.grid}>{children}</div>;
}
