"use client";

import dynamic from "next/dynamic";
import { useSearchParams } from "next/navigation";
import { Suspense, useCallback, useEffect, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { PackContents } from "@/components/PackContents";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { formatPrice, getPacks, packsHref, pageNumber, type PublicPack } from "@/lib/packs";
import { BuyButton } from "./BuyButton";
import styles from "./page.module.css";

/** Three.js is large and needs a browser, so it is fetched only once there is a pack to show. */
const PackViewer = dynamic(() => import("@/components/pack/PackViewer"), { ssr: false });

/** The packs on sale, one at a time, readable signed out. Buying needs a collector account. `?page=` picks the pack. */
export default function Packs() {
  return (
    <AppShell current="packs">
      <h1>Packs on sale</h1>

      {/* useSearchParams needs a boundary for the page to be prerendered */}
      <Suspense fallback={<Loading />}>
        <PackList />
      </Suspense>

      <p className="muted">
        Payments are simulated: no money moves. Within a rarity, every card still in stock is equally likely, and no card appears
        twice in one pack. Before your first pack we ask for your birth date and country, under Profile, Account.
      </p>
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

  const [way, setWay] = useState<1 | -1>(1);
  // while a pack is being held the shown one stays, so the answer is about the pack on screen
  const [holding, setHolding] = useState(false);
  const count = packs?.length ?? 0;
  // packs sell out, so a remembered place can be past the end
  const page = Math.min(requested, count);
  const turn = useCallback(
    (to: 1 | -1) => {
      if (holding) return;
      setWay(to);
      // in place: turning through the packs should not fill the Back button's history
      window.history.replaceState(null, "", packsHref(((page - 1 + to + count) % count) + 1));
    },
    [page, count, holding],
  );

  if (failed) return <ErrorState message="Could not load the packs." retryHref={packsHref(requested)} />;
  if (!packs) return <Loading />;
  if (packs.length === 0) return <EmptyState title="No packs on sale right now" />;

  const pack = packs[page - 1];

  return (
    <section className={styles.shop} aria-label="Packs on sale">
      <div
        className={styles.stage}
        onKeyDown={(event) => {
          if (packs.length < 2 || (event.key !== "ArrowLeft" && event.key !== "ArrowRight")) return;
          // with a modifier it is the browser's, such as Alt+Left to go back
          if (event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
          event.preventDefault();
          turn(event.key === "ArrowRight" ? 1 : -1);
        }}
      >
        <PackViewer packs={packs} index={page - 1} way={way} onTurn={turn} />
        {packs.length > 1 && (
          <>
            <button className={`${styles.turn} ${styles.left}`} type="button" onClick={() => turn(-1)} aria-label="Previous pack" aria-disabled={holding}>
              <Chevron />
            </button>
            <button className={`${styles.turn} ${styles.right}`} type="button" onClick={() => turn(1)} aria-label="Next pack" aria-disabled={holding}>
              <Chevron />
            </button>
          </>
        )}
      </div>

      <div className={styles.details}>
        <p className="muted" role="status">
          Pack {page} of {packs.length}
          <span className={styles.spoken}>: {pack.name}</span>
        </p>
        <h2>{pack.name}</h2>
        <PackContents pack={pack} price={formatPrice(pack.priceMinor, pack.currency)}>
          {/* a new button per pack, so one pack's message never stands under another */}
          <BuyButton key={pack.packId} pack={pack} page={page} onBusy={setHolding} />
        </PackContents>
      </div>
    </section>
  );
}

function Chevron() {
  return (
    <svg viewBox="0 0 24 24" width="24" height="24" fill="none" stroke="currentColor" strokeWidth="2.5" aria-hidden="true">
      <path d="M15 5l-7 7 7 7" strokeLinecap="round" strokeLinejoin="round" />
    </svg>
  );
}
