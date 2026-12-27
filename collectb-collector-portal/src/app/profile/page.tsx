"use client";

import { Suspense, useCallback, useEffect, useRef, useState, type MouseEvent } from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { CollectibleCard, CollectibleGrid } from "@/components/CollectibleCard";
import { ItemDetail } from "@/components/ItemDetail";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ApiError, artworkUrl, getMyVault, type VaultItem } from "@/lib/api";
import { leaveIfSignedOut, useSession } from "@/lib/useSession";
import { itemState, rarities } from "@/lib/vault";
import styles from "./page.module.css";

type State =
  | { kind: "loading" }
  | { kind: "ready"; items: VaultItem[] }
  | { kind: "none" }
  | { kind: "error" };

/** Authenticated home: the collector's own collection. `?item=` opens one item. */
export default function MyCollection() {
  return (
    <AppShell current="profile" section="collection">
      <Breadcrumbs trail={[{ label: "Profile", href: "/profile" }]} current="My collection" />
      <h1>My collection</h1>
      {/* useSearchParams needs a boundary for the page to be prerendered */}
      <Suspense fallback={<Loading />}>
        <Collection />
      </Suspense>
    </AppShell>
  );
}

const POLL_MS = 5000;

function Collection() {
  const session = useSession();
  const router = useRouter();
  const selectedId = useSearchParams().get("item");
  const [state, setState] = useState<State>({ kind: "loading" });
  const [rarity, setRarity] = useState<string | null>(null);
  // whether the open item was reached from this gallery, so closing can simply go back
  const openedHere = useRef(false);
  const lastSelected = useRef<string | null>(null);

  const load = useCallback(() => {
    if (!session) return;
    getMyVault(session.accessToken).then(
      (items) => setState({ kind: "ready", items }),
      (error) => {
        leaveIfSignedOut(error, router);
        // 403: no collector permission; 404: the permission but no profile row. Both mean "not a collector".
        const none = error instanceof ApiError && (error.status === 403 || error.status === 404);
        // a failed refresh after a token renewal keeps what is already on screen
        setState((current) => (current.kind === "ready" ? current : { kind: none ? "none" : "error" }));
      },
    );
  }, [session, router]);

  useEffect(load, [load]);

  // an offer may have been answered while the collector was away
  useEffect(() => {
    window.addEventListener("focus", load);
    return () => window.removeEventListener("focus", load);
  }, [load]);

  // an item being confirmed changes on the server, so ask again until none is
  const waiting = state.kind === "ready" && state.items.some((item) => ["Confirming", "Transfer pending"].includes(itemState(item).badge ?? ""));
  useEffect(() => {
    if (!waiting) return;
    const timer = setInterval(load, POLL_MS);
    return () => clearInterval(timer);
  }, [waiting, load]);

  // back on the gallery, focus returns to the card that was open
  useEffect(() => {
    if (!selectedId && lastSelected.current) {
      document.querySelector<HTMLElement>(`[data-item="${lastSelected.current}"]`)?.focus({ preventScroll: true });
      openedHere.current = false;
    }
    lastSelected.current = selectedId;
  }, [selectedId]);

  const close = useCallback(() => {
    if (openedHere.current) router.back();
    else router.replace("/profile", { scroll: false });
  }, [router]);

  if (state.kind === "loading") return <Loading />;
  if (state.kind === "none") return <EmptyState title="This account has no collector profile." />;
  if (state.kind === "error") return <ErrorState message="Could not load your collection." retryHref="/profile" />;

  const { items } = state;
  if (items.length === 0) {
    return (
      <EmptyState title="No collectibles yet">
        <p className="muted">Cards appear here once you open a pack.</p>
        <p>
          <Link className="button button--primary" href="/packs">
            Browse packs on sale
          </Link>
        </p>
        <p>
          Already bought one? <Link href="/profile/packs">Open it in My packs</Link>
        </p>
      </EmptyState>
    );
  }

  const names = rarities(items);
  const shown = rarity === null ? items : items.filter((item) => item.rarity?.trim() === rarity);
  const selected = items.find((item) => item.adcId === selectedId);
  const confirming = items.filter((item) => itemState(item).badge === "Confirming").length;

  function open(event: MouseEvent) {
    // a modified click opens another tab and leaves this history alone
    if (!selectedId && !event.ctrlKey && !event.metaKey && !event.shiftKey) openedHere.current = true;
  }

  return (
    <div className={selected ? styles.withDetail : undefined}>
      <div className={styles.list}>
        <p className={styles.summary}>
          {items.length} {items.length === 1 ? "item" : "items"}
          {confirming > 0 && ` · ${confirming} confirming`}
        </p>
        {selectedId && !selected && <p role="status">That item is not in your collection.</p>}
        {names.length > 1 && (
          <div className={styles.filters} role="group" aria-label="Rarity">
            {[null, ...names].map((name) => (
              <button key={name ?? ""} type="button" aria-pressed={rarity === name} onClick={() => setRarity(name)}>
                {name ?? "All"}
              </button>
            ))}
          </div>
        )}
        <CollectibleGrid>
          {shown.map((item) => (
            <Link
              key={item.adcId}
              className={styles.item}
              href={`/profile?item=${encodeURIComponent(item.adcId)}`}
              // switching between items does not pile up history entries
              replace={!!selectedId}
              scroll={false}
              data-item={item.adcId}
              aria-current={item.adcId === selectedId ? "true" : undefined}
              onClick={open}
            >
              <CollectibleCard
                name={item.templateName ?? "Unnamed item"}
                rarity={item.rarity}
                serial={item.serial}
                editionSize={item.editionSize}
                imageUrl={artworkUrl(item.templateId)}
                notice={itemState(item).badge}
              />
            </Link>
          ))}
        </CollectibleGrid>
      </div>
      {selected && session && (
        <ItemDetail item={selected} accessToken={session.accessToken} onChanged={load} onClose={close} />
      )}
    </div>
  );
}
