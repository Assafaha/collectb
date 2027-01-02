"use client";

import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { Suspense, useEffect, useRef, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { FilterBar, SearchBox } from "@/components/Filters";
import { Pager } from "@/components/Pager";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { getBrandCollections, getBrandOptions, type PublicBrand } from "@/lib/catalog";
import { COMMUNITY_ENABLED } from "@/lib/config";
import { pageNumber } from "@/lib/packs";
import styles from "./page.module.css";

type Filters = { q: string; brand: string; onSale: boolean };

function hrefOf({ q, brand, onSale }: Filters, page = 1) {
  const query = new URLSearchParams();
  if (q) query.set("q", q);
  if (brand) query.set("brand", brand);
  if (onSale) query.set("onSale", "true");
  if (page > 1) query.set("page", String(page));
  return query.size ? `/collections?${query}` : "/collections";
}

/** The public side: every brand's released collections, readable signed out. */
export default function Collections() {
  return (
    <AppShell current="collections">
      <h1>Collections</h1>
      <p className="muted">
        What brands have released. What you own is in <Link href="/profile">My collection</Link>.
      </p>
      {/* useSearchParams needs a boundary for the page to be prerendered */}
      <Suspense fallback={<Loading />}>
        <Brands />
      </Suspense>
    </AppShell>
  );
}

type Result = { key: string; data?: Awaited<ReturnType<typeof getBrandCollections>> };

function Brands() {
  const params = useSearchParams();
  const router = useRouter();
  const page = pageNumber(params.get("page"));
  const q = params.get("q")?.trim().slice(0, 100) ?? "";
  const brand = params.get("brand") ?? "";
  const onSale = params.get("onSale") === "true";
  const filters = { q, brand, onSale };
  const href = (number: number) => hrefOf(filters, number);
  const key = href(page);
  const [result, setResult] = useState<Result>();
  const [options, setOptions] = useState<PublicBrand[]>([]);
  const box = useRef<HTMLInputElement>(null);

  useEffect(() => {
    // without the list the brand filter is simply not offered
    getBrandOptions().then(setOptions, () => {});
  }, []);

  useEffect(() => {
    let stale = false;
    const key = hrefOf({ q, brand, onSale }, page);
    getBrandCollections(page, { q, brand, onSale }).then(
      (data) => stale || setResult({ key, data }),
      () => stale || setResult({ key }),
    );
    return () => {
      stale = true;
    };
  }, [page, q, brand, onSale]);

  // a changed filter starts again at the first page
  function apply(change: Partial<Filters>) {
    const typed = box.current?.value.trim() ?? q;
    router.replace(hrefOf({ ...filters, q: typed, ...change }), { scroll: false });
  }
  const filtered = !!q || !!brand || onSale;
  // the answer for another address is not shown while this one loads
  const current = result?.key === key ? result : undefined;
  const data = current?.data;

  return (
    <>
      <FilterBar>
        <SearchBox
          inputRef={box}
          label="Search brands and collections"
          value={q}
          onSearch={(text) => apply({ q: text })}
        />
        {options.length > 1 && (
          <label>
            Brand
            <select value={brand} onChange={(event) => apply({ brand: event.target.value })}>
              <option value="">All brands</option>
              {brand && !options.some((option) => option.brandId === brand) && (
                <option value={brand}>Chosen brand</option>
              )}
              {options.map((option) => (
                <option key={option.brandId} value={option.brandId}>
                  {option.name}
                </option>
              ))}
            </select>
          </label>
        )}
        <label data-check>
          <input type="checkbox" checked={onSale} onChange={(event) => apply({ onSale: event.target.checked })} />
          With packs on sale
        </label>
      </FilterBar>
      {filtered && (
        <p>
          <Link href="/collections" replace scroll={false} onClick={() => box.current && (box.current.value = "")}>
            Clear filters
          </Link>
        </p>
      )}
      {!current && <Loading />}
      {current && !data && <ErrorState message="Could not load the collections." retryHref={href(page)} />}
      {data && data.items.length === 0 && (
        <EmptyState
          title={q ? `No collections match “${q}”` : filtered ? "No collections match" : "No collections yet"}
        />
      )}
      {data?.items.map(({ brand, collections }) => (
        <section key={brand.brandId} aria-label={brand.name}>
          <h2>{brand.name}</h2>
          {brand.description && <p className="muted">{brand.description}</p>}
          {COMMUNITY_ENABLED && (
            <p>
              <Link href={`/community/${brand.brandId}`}>Chat about {brand.name}</Link>
            </p>
          )}
          {collections.length === 0 && <p className="muted">No released collections yet.</p>}
          <ul className={styles.list}>
            {collections.map((collection) => (
              <li key={collection.collectionId} className="card">
                <h3>
                  <Link href={`/collections/${collection.collectionId}`}>{collection.name}</Link>
                </h3>
                {collection.description && <p className="muted">{collection.description}</p>}
              </li>
            ))}
          </ul>
        </section>
      ))}
      {data && data.totalPages > 1 && <Pager page={data.page} pages={data.totalPages} href={href} />}
    </>
  );
}
