"use client";

import Link from "next/link";
import { useSearchParams } from "next/navigation";
import { Suspense, useEffect, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { Pager } from "@/components/Pager";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { getBrandCollections } from "@/lib/catalog";
import { COMMUNITY_ENABLED } from "@/lib/config";
import { pageNumber } from "@/lib/packs";
import styles from "./page.module.css";

const href = (page: number) => (page > 1 ? `/collections?page=${page}` : "/collections");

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

type Result = { page: number; data?: Awaited<ReturnType<typeof getBrandCollections>> };

function Brands() {
  const page = pageNumber(useSearchParams().get("page"));
  const [result, setResult] = useState<Result>();

  useEffect(() => {
    let stale = false;
    getBrandCollections(page).then(
      (data) => stale || setResult({ page, data }),
      () => stale || setResult({ page }),
    );
    return () => {
      stale = true;
    };
  }, [page]);

  // the answer for another page is not shown while this one loads
  if (result?.page !== page) return <Loading />;
  if (!result.data) return <ErrorState message="Could not load the collections." retryHref={href(page)} />;
  const { items, totalPages } = result.data;
  if (items.length === 0) return <EmptyState title="No collections yet" />;

  return (
    <>
      {items.map(({ brand, collections }) => (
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
      {totalPages > 1 && <Pager page={result.data.page} pages={totalPages} href={href} />}
    </>
  );
}
