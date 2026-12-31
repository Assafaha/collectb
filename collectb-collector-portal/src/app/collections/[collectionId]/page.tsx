"use client";

import Link from "next/link";
import { useParams, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { CollectibleGrid } from "@/components/CollectibleCard";
import { Pager } from "@/components/Pager";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { getCollection, NotPublicError } from "@/lib/catalog";
import { cardHref } from "@/lib/market";
import { formatPrice, getPacks, packsHref, pageNumber, type PublicPack } from "@/lib/packs";
import styles from "../page.module.css";

/** One public collection and its items. These are what exists, not what anyone owns: no serial numbers. */
export default function Collection() {
  return (
    <AppShell current="collections">
      {/* useSearchParams needs a boundary for the page to be prerendered */}
      <Suspense fallback={<Loading />}>
        <Items />
      </Suspense>
    </AppShell>
  );
}

type Result = { key: string; data?: Awaited<ReturnType<typeof getCollection>>; missing?: boolean };

function Items() {
  const { collectionId } = useParams<{ collectionId: string }>();
  const page = pageNumber(useSearchParams().get("page"));
  const key = `${collectionId}:${page}`;
  const [result, setResult] = useState<Result>();
  const href = (number: number) => `/collections/${collectionId}${number > 1 ? `?page=${number}` : ""}`;

  useEffect(() => {
    let stale = false;
    const key = `${collectionId}:${page}`;
    getCollection(collectionId, page).then(
      (data) => stale || setResult({ key, data }),
      (error) => stale || setResult({ key, missing: error instanceof NotPublicError }),
    );
    return () => {
      stale = true;
    };
  }, [collectionId, page]);

  const current = result?.key === key ? result : undefined;
  const data = current?.data;

  return (
    <>
      <Breadcrumbs trail={[{ label: "Collections", href: "/collections" }]} current={data?.collection.name ?? "Collection"} />
      <h1>{data?.collection.name ?? "Collection"}</h1>
      {!current && <Loading />}
      {current?.missing && <EmptyState title="That collection was not found." />}
      {current && !current.missing && !data && <ErrorState message="Could not load the collection." retryHref={href(page)} />}
      {data && (
        <>
          {data.collection.description && <p className="muted">{data.collection.description}</p>}
          <p className="muted">
            {data.templates.totalItems} {data.templates.totalItems === 1 ? "item" : "items"}
            {data.templates.totalPages > 1 && ` · page ${data.templates.page} of ${data.templates.totalPages}`}
          </p>
          <CollectibleGrid>
            {data.templates.items.map((item) => (
              <figure key={item.templateId} className={`card ${styles.item}`}>
                {item.mediaUrl && (
                  // eslint-disable-next-line @next/next/no-img-element -- media URLs are signed and short-lived
                  <img className={styles.art} src={item.mediaUrl} alt="" loading="lazy" />
                )}
                <figcaption>
                  <Link className={styles.link} href={cardHref(collectionId, item.templateId)}>
                    <strong>{item.displayName}</strong>
                  </Link>
                  <br />
                  <span className="muted">
                    {item.rarity ? `${item.rarity} · ` : ""}edition of {item.editionSize}
                  </span>
                </figcaption>
              </figure>
            ))}
          </CollectibleGrid>
          {data.templates.totalPages > 1 && <Pager page={data.templates.page} pages={data.templates.totalPages} href={href} />}
          <PacksOfCollection collectionId={collectionId} />
        </>
      )}
    </>
  );
}

/** The packs on sale that draw from this collection; nothing is shown when there are none. */
function PacksOfCollection({ collectionId }: { collectionId: string }) {
  const [packs, setPacks] = useState<PublicPack[]>([]);

  useEffect(() => {
    getPacks().then(setPacks, () => {});
  }, []);

  if (!packs.some((pack) => pack.collectionId === collectionId)) return null;
  return (
    <>
      <h2>Packs from this collection</h2>
      <ul>
        {packs.map(
          (pack, index) =>
            pack.collectionId === collectionId && (
              <li key={pack.packId}>
                <Link href={packsHref(index + 1)}>{pack.name}</Link>{" "}
                {formatPrice(pack.priceMinor, pack.currency)}
              </li>
            ),
        )}
      </ul>
    </>
  );
}
