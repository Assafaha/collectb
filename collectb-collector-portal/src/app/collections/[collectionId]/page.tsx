"use client";

import Link from "next/link";
import { useParams, useRouter, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useRef, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { CollectibleGrid } from "@/components/CollectibleCard";
import { FilterBar, SearchBox } from "@/components/Filters";
import { Pager } from "@/components/Pager";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { getCollection, getRarities, NotPublicError, type TemplateSort } from "@/lib/catalog";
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

const SORTS: Record<TemplateSort, string> = {
  SET: "Set order",
  NAME: "Name",
  RARITY: "Rarest first",
  EDITION: "Smallest edition first",
};

function Items() {
  const { collectionId } = useParams<{ collectionId: string }>();
  const params = useSearchParams();
  const router = useRouter();
  const page = pageNumber(params.get("page"));
  const q = params.get("q")?.trim().slice(0, 100) ?? "";
  const rarity = params.get("rarity")?.trim().slice(0, 100) ?? "";
  const asked = params.get("sort") ?? "";
  const sort = (Object.hasOwn(SORTS, asked) ? asked : "SET") as TemplateSort;
  const [result, setResult] = useState<Result>();
  const [rarities, setRarities] = useState<{ collectionId: string; names: string[] }>();
  const box = useRef<HTMLInputElement>(null);

  const hrefOf = (filters: { q: string; rarity: string; sort: TemplateSort }, number = 1) => {
    const query = new URLSearchParams();
    if (filters.q) query.set("q", filters.q);
    if (filters.rarity) query.set("rarity", filters.rarity);
    if (filters.sort !== "SET") query.set("sort", filters.sort);
    if (number > 1) query.set("page", String(number));
    return `/collections/${collectionId}${query.size ? `?${query}` : ""}`;
  };
  const href = (number: number) => hrefOf({ q, rarity, sort }, number);
  const key = JSON.stringify([collectionId, page, q, rarity, sort]);
  // a changed filter starts again at the first page
  function apply(change: Partial<{ q: string; rarity: string; sort: TemplateSort }>) {
    const typed = box.current?.value.trim() ?? q;
    router.replace(hrefOf({ q: typed, rarity, sort, ...change }), { scroll: false });
  }

  useEffect(() => {
    // without the list the rarity filter is simply not offered
    getRarities(collectionId).then(
      (names) => setRarities({ collectionId, names }),
      () => {},
    );
  }, [collectionId]);

  useEffect(() => {
    let stale = false;
    const key = JSON.stringify([collectionId, page, q, rarity, sort]);
    getCollection(collectionId, page, { q, rarity, sort }).then(
      (data) => stale || setResult({ key, data }),
      (error) => stale || setResult({ key, missing: error instanceof NotPublicError }),
    );
    return () => {
      stale = true;
    };
  }, [collectionId, page, q, rarity, sort]);

  const current = result?.key === key ? result : undefined;
  const data = current?.data;
  // the name stays while a changed filter loads
  const collection = result?.data?.collection.collectionId === collectionId ? result.data.collection : undefined;
  const names = rarities?.collectionId === collectionId ? rarities.names : [];
  const options = rarity && !names.includes(rarity) ? [rarity, ...names] : names;
  const filtered = !!q || !!rarity;

  return (
    <>
      <Breadcrumbs trail={[{ label: "Collections", href: "/collections" }]} current={collection?.name ?? "Collection"} />
      <h1>{collection?.name ?? "Collection"}</h1>
      {collection?.description && <p className="muted">{collection.description}</p>}
      {!current?.missing && (
        <FilterBar>
          <SearchBox inputRef={box} label="Search cards" value={q} onSearch={(text) => apply({ q: text })} />
          {options.length > 0 && (
            <label>
              Rarity
              <select value={rarity} onChange={(event) => apply({ rarity: event.target.value })}>
                <option value="">All rarities</option>
                {options.map((name) => (
                  <option key={name} value={name}>
                    {name}
                  </option>
                ))}
              </select>
            </label>
          )}
          <label>
            Sort
            <select value={sort} onChange={(event) => apply({ sort: event.target.value as TemplateSort })}>
              {Object.entries(SORTS).map(([value, label]) => (
                <option key={value} value={value}>
                  {label}
                </option>
              ))}
            </select>
          </label>
        </FilterBar>
      )}
      {filtered && !current?.missing && (
        <p>
          <Link
            href={hrefOf({ q: "", rarity: "", sort })}
            replace
            scroll={false}
            onClick={() => box.current && (box.current.value = "")}
          >
            Clear filters
          </Link>
        </p>
      )}
      {!current && <Loading />}
      {current?.missing && <EmptyState title="That collection was not found." />}
      {current && !current.missing && !data && <ErrorState message="Could not load the collection." retryHref={href(page)} />}
      {data && (
        <>
          <p className="muted" role="status">
            {data.templates.totalItems} {filtered && "matching "}
            {data.templates.totalItems === 1 ? "item" : "items"}
            {data.templates.totalPages > 1 && ` · page ${data.templates.page} of ${data.templates.totalPages}`}
          </p>
          {data.templates.totalItems === 0 && (
            <EmptyState title={filtered ? (q ? `No cards match “${q}”` : "No cards match") : "No cards released yet"} />
          )}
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
