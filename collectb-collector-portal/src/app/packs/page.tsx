"use client";

import { useSearchParams } from "next/navigation";
import { Suspense, useEffect, useRef, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { PackContents } from "@/components/PackContents";
import { Pager } from "@/components/Pager";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { formatPrice, getPacks, PACKS_PER_PAGE, packsHref, pageNumber, type PublicPack } from "@/lib/packs";
import { BuyButton } from "./BuyButton";
import styles from "./page.module.css";

/** The packs on sale, readable signed out. Buying needs a collector account. `?page=` picks the page. */
export default function Packs() {
  return (
    <AppShell current="packs">
      <h1>Packs on sale</h1>
      <p className="muted">
        Payments are simulated: no money moves. Within a rarity, every card still in stock is equally likely, and no card appears
        twice in one pack. Before your first pack we ask for your birth date and country, under Profile, Account.
      </p>

      {/* useSearchParams needs a boundary for the page to be prerendered */}
      <Suspense fallback={<Loading />}>
        <PackList />
      </Suspense>
    </AppShell>
  );
}

function PackList() {
  const requested = pageNumber(useSearchParams().get("page"));
  const [packs, setPacks] = useState<PublicPack[]>();
  const [failed, setFailed] = useState(false);

  useEffect(() => {
    getPacks().then(setPacks, () => setFailed(true));
  }, []);

  // Previous and Next go away at the ends, so after a change of page focus moves to the line saying where you are
  const position = useRef<HTMLParagraphElement>(null);
  const previous = useRef(requested);
  useEffect(() => {
    if (previous.current === requested) return;
    previous.current = requested;
    position.current?.focus({ preventScroll: true });
  }, [requested]);

  if (failed) return <ErrorState message="Could not load the packs." retryHref={packsHref(requested)} />;
  if (!packs) return <Loading />;
  if (packs.length === 0) return <EmptyState title="No packs on sale right now" />;

  // the API sends every pack on sale at once, so the pages are cut here
  const pages = Math.ceil(packs.length / PACKS_PER_PAGE);
  // packs sell out, so a remembered page can be past the end
  const page = Math.min(requested, pages);
  const first = (page - 1) * PACKS_PER_PAGE;
  const shown = packs.slice(first, first + PACKS_PER_PAGE);

  return (
    <>
      <p className="muted" role="status" ref={position} tabIndex={-1}>
        {pages > 1
          ? `Page ${page} of ${pages}: packs ${first + 1}–${first + shown.length} of ${packs.length}`
          : `${packs.length} ${packs.length === 1 ? "pack" : "packs"}`}
      </p>

      <ul className={styles.list}>
        {shown.map((pack) => (
          <li key={pack.packId} className="card">
            <h2>{pack.name}</h2>
            <PackContents pack={pack} price={formatPrice(pack.priceMinor, pack.currency)} />
            <BuyButton pack={pack} page={page} />
          </li>
        ))}
      </ul>

      {pages > 1 && <Pager page={page} pages={pages} href={packsHref} />}
    </>
  );
}
