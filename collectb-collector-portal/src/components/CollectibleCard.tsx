import styles from "./CollectibleCard.module.css";

export interface CollectibleCardProps {
  name: string;
  /** Free text in the catalog today; the four known values get their own rim, anything else looks common. */
  rarity?: string | null;
  serial: number;
  editionSize?: number;
  imageUrl?: string;
  /** Issuance or mint not finished yet: shown as "Confirming", never as if it were done. */
  confirming?: boolean;
}

const KNOWN_RARITIES = ["legendary", "epic", "rare", "common"];

export function CollectibleCard({ name, rarity, serial, editionSize, imageUrl, confirming }: CollectibleCardProps) {
  const tier = rarity?.trim().toLowerCase() ?? "";
  const edition = editionSize ? `${serial} / ${editionSize}` : `No. ${serial}`;
  return (
    <figure
      className={`${styles.card} ${confirming ? styles.confirming : ""}`}
      data-rarity={KNOWN_RARITIES.includes(tier) ? tier : "common"}
    >
      {imageUrl ? (
        // eslint-disable-next-line @next/next/no-img-element -- media URLs are signed and short-lived, not optimisable
        <img className={styles.art} src={imageUrl} alt="" loading="lazy" />
      ) : (
        <span className={styles.placeholder} aria-hidden="true">
          {name.charAt(0)}
        </span>
      )}
      {confirming && <span className={styles.badge}>Confirming</span>}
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
