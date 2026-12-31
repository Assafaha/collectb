"use client";

import { Suspense, useCallback, useEffect, useMemo, useRef, useState, type MouseEvent } from "react";
import Link from "next/link";
import { useRouter, useSearchParams } from "next/navigation";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { CollectibleCard, CollectibleGrid } from "@/components/CollectibleCard";
import { FilterBar } from "@/components/Filters";
import { ItemDetail } from "@/components/ItemDetail";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ApiError, artworkUrl, getMyVault, type VaultItem } from "@/lib/api";
import { leaveIfSignedOut, useSession } from "@/lib/useSession";
import {
  ACQUIRED,
  byBrand,
  filterVault,
  itemState,
  NO_FILTERS,
  rarities,
  readVaultView,
  sortVault,
  statusName,
  type VaultFilters,
  type VaultSort,
  type VaultView,
  writeVaultView,
} from "@/lib/vault";
import styles from "./page.module.css";

const SORTS: Record<VaultSort, string> = {
  newest: "Newest first",
  oldest: "Oldest first",
  rarity: "Rarest first",
  name: "Name",
  serial: "Lowest serial first",
};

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

function countOf(items: VaultItem[]) {
  return `${items.length} ${items.length === 1 ? "item" : "items"}`;
}

function Collection() {
  const session = useSession();
  const router = useRouter();
  const selectedId = useSearchParams().get("item");
  const [state, setState] = useState<State>({ kind: "loading" });
  // kept for the tab, not in the address, so opening an item, reloading or visiting another page leaves them alone
  const userId = session?.me.userId;
  const saved = useMemo(() => readVaultView(userId), [userId]);
  const [changed, setChanged] = useState<VaultView>();
  const { filters, sort } = changed ?? saved;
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
  const shown = filterVault(items, filters);
  const visible = new Set(shown);
  // grouped before filtering and sorting, so neither changes the order of the brands
  const groups = byBrand(items)
    .map((group) => ({ ...group, items: sortVault(group.items.filter((item) => visible.has(item)), sort) }))
    .filter((group) => group.items.length > 0);
  const filtered = Object.values(filters).some(Boolean);
  function show(view: VaultView) {
    setChanged(view);
    if (userId) writeVaultView(userId, view);
  }
  const change = (next: Partial<VaultFilters>) => show({ sort, filters: { ...filters, ...next } });
  const selected = items.find((item) => item.adcId === selectedId);
  const confirming = items.filter((item) => itemState(item).badge === "Confirming").length;

  function open(event: MouseEvent) {
    // a modified click opens another tab and leaves this history alone
    if (!selectedId && !event.ctrlKey && !event.metaKey && !event.shiftKey) openedHere.current = true;
  }

  return (
    <div className={selected ? styles.withDetail : undefined}>
      <div className={styles.list}>
        <div className={styles.summary}>
          <p role="status">
            {filtered && `${shown.length} of `}
            {countOf(items)}
            {confirming > 0 && ` · ${confirming} confirming`}
          </p>
          {filtered && (
            <button type="button" className={styles.clear} onClick={() => show({ sort, filters: NO_FILTERS })}>
              Clear filters
            </button>
          )}
        </div>
        {selectedId && !selected && <p role="status">That item is not in your collection.</p>}
        {items.length > 1 && (
          <FilterBar>
            <label data-grow>
              Search
              <input
                type="search"
                value={filters.q}
                placeholder="Name or #serial"
                maxLength={100}
                onChange={(event) => change({ q: event.target.value })}
              />
            </label>
            <label>
              Sort within each brand
              <select value={sort} onChange={(event) => show({ filters, sort: event.target.value as VaultSort })}>
                {Object.entries(SORTS).map(([value, label]) => (
                  <option key={value} value={value}>
                    {label}
                  </option>
                ))}
              </select>
            </label>
          </FilterBar>
        )}
        {names.length > 1 && (
          <div className={styles.filters} role="group" aria-label="Rarity">
            {["", ...names].map((name) => (
              <button
                key={name}
                type="button"
                aria-pressed={filters.rarity === name}
                onClick={() => change({ rarity: name })}
              >
                {name || "All"}
              </button>
            ))}
          </div>
        )}
        {items.length > 1 && <MoreFilters items={items} filters={filters} onChange={change} />}
        {shown.length === 0 && (
          <EmptyState title={filters.q.trim() ? `No cards match “${filters.q.trim()}”` : "No cards match"}>
            <p className="muted">Try clearing the filters.</p>
          </EmptyState>
        )}
        {groups.map((group) => (
          <section key={group.brandId} className={styles.brand} aria-labelledby={`brand-${group.brandId}`}>
            <h2 id={`brand-${group.brandId}`}>{group.name}</h2>
            <p className={styles.count}>{countOf(group.items)}</p>
            <CollectibleGrid>
              {group.items.map((item) => (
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
          </section>
        ))}
      </div>
      {selected && session && (
        <ItemDetail item={selected} accessToken={session.accessToken} onChanged={load} onClose={close} />
      )}
    </div>
  );
}

type Option = [value: string, label: string];

/** The distinct values the items have, by label; a chosen one stays listed after the last item that had it is gone. */
function optionsOf(pairs: [string | null, string][], chosen: string, chosenLabel = chosen): Option[] {
  const found = new Map(pairs.filter((pair): pair is Option => !!pair[0]));
  if (chosen && !found.has(chosen)) found.set(chosen, chosenLabel);
  return [...found].sort((a, b) => a[1].localeCompare(b[1]));
}

/** The less used filters, folded away. One that could not narrow anything is not offered. */
function MoreFilters({
  items,
  filters,
  onChange,
}: {
  items: VaultItem[];
  filters: VaultFilters;
  onChange: (next: Partial<VaultFilters>) => void;
}) {
  const inBrand = filters.brand ? items.filter((item) => item.brandId === filters.brand) : items;
  const brands = optionsOf(
    items.map((item) => [item.brandId, item.brandName ?? "Unknown brand"]),
    filters.brand,
    "Brand no longer held",
  );
  const collections = optionsOf(
    inBrand.map((item) => {
      const name = item.collectionName ?? "";
      // two brands may each have a set of the same name
      const shared = inBrand.some((other) => other.collectionName === name && other.collectionId !== item.collectionId);
      return [name ? item.collectionId : null, shared ? `${name} (${item.brandName})` : name];
    }),
    filters.collection,
    "Collection no longer held",
  );
  const statuses = optionsOf(
    items.map((item) => [statusName(item), statusName(item)]),
    filters.status,
  );
  const acquired = optionsOf(
    items.map((item) => [item.acquisitionType, ACQUIRED[item.acquisitionType] ?? item.acquisitionType]),
    filters.acquired,
    ACQUIRED[filters.acquired],
  );
  const hasDuplicates =
    filters.duplicates || filterVault(items, { ...NO_FILTERS, duplicates: true }).length > 0;

  const selects = [
    { key: "brand" as const, label: "Brand", all: "All brands", options: brands },
    { key: "collection" as const, label: "Collection", all: "All collections", options: collections },
    { key: "status" as const, label: "Status", all: "Any status", options: statuses },
    { key: "acquired" as const, label: "How I got it", all: "Any", options: acquired },
  ].filter(({ key, options }) => !!filters[key] || options.length > 1);
  if (selects.length === 0 && !hasDuplicates) return null;
  const active = selects.filter(({ key }) => !!filters[key]).length + (filters.duplicates ? 1 : 0);

  return (
    <details className={styles.more}>
      <summary>More filters{active > 0 && ` (${active})`}</summary>
      <FilterBar>
        {selects.map(({ key, label, all, options }) => (
          <label key={key}>
            {label}
            <select
              value={filters[key]}
              // a collection belongs to one brand, so choosing another brand lets it go
              onChange={(event) =>
                onChange(key === "brand" ? { brand: event.target.value, collection: "" } : { [key]: event.target.value })
              }
            >
              <option value="">{all}</option>
              {options.map(([value, text]) => (
                <option key={value} value={value}>
                  {text}
                </option>
              ))}
            </select>
          </label>
        ))}
        {hasDuplicates && (
          <label data-check>
            <input
              type="checkbox"
              checked={filters.duplicates}
              onChange={(event) => onChange({ duplicates: event.target.checked })}
            />
            Duplicates only
          </label>
        )}
      </FilterBar>
    </details>
  );
}
