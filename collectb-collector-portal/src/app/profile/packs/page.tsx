"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useRef, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { CollectibleCard, CollectibleGrid } from "@/components/CollectibleCard";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ApiError, artworkUrl } from "@/lib/api";
import { cardsLabel } from "@/lib/packs";
import { getOpenedPacks, getSealedPacks, openPack, type OpenedCard, type OpenedPack, type SealedPack } from "@/lib/shop";
import { leaveIfSignedOut, useSession } from "@/lib/useSession";
import styles from "./page.module.css";

interface Packs {
  sealed: SealedPack[];
  opened: OpenedPack[];
}

const POLL_MS = 5000;

/** The collector's packs: sealed ones to open, opened ones to look at again. */
export default function MyPacks() {
  return (
    <AppShell current="profile" section="packs">
      <Content />
    </AppShell>
  );
}

function Content() {
  const session = useSession();
  const token = session?.accessToken;
  const router = useRouter();
  const [packs, setPacks] = useState<Packs>();
  const [failed, setFailed] = useState(false);
  const [reveal, setReveal] = useState<{ packId: string; name: string; cards: OpenedCard[]; fresh: boolean }>();
  const [busy, setBusy] = useState<string>();
  const [error, setError] = useState("");

  const load = useCallback(() => {
    if (!token) return;
    Promise.all([getSealedPacks(token), getOpenedPacks(token)]).then(
      ([sealed, opened]) => setPacks({ sealed, opened }),
      // a failed refresh keeps what is already on screen
      (failure) => {
        leaveIfSignedOut(failure, router);
        setFailed(true);
      },
    );
  }, [token, router]);

  useEffect(load, [load]);

  // a pack being confirmed changes on the server, so ask again until none is
  const waiting = !!packs?.sealed.some((pack) => !pack.openable || pack.transferConfirming);
  useEffect(() => {
    if (!waiting) return;
    const timer = setInterval(load, POLL_MS);
    return () => clearInterval(timer);
  }, [waiting, load]);

  async function open(packId: string, name: string, fresh: boolean) {
    if (!token) return;
    setBusy(packId);
    setError("");
    try {
      setReveal({ packId, name, cards: await openPack(token, packId), fresh });
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : "Could not reach your packs. Try again.");
    } finally {
      setBusy(undefined);
      load();
    }
  }

  const close = () => setReveal(undefined);
  const header = (
    <>
      {reveal ? (
        <Breadcrumbs
          trail={[
            { label: "Profile", href: "/profile" },
            { label: "My packs", onClick: close },
          ]}
          current={reveal.name}
        />
      ) : (
        <Breadcrumbs trail={[{ label: "Profile", href: "/profile" }]} current="My packs" />
      )}
      <h1>My packs</h1>
    </>
  );

  if (!packs) {
    return (
      <>
        {header}
        {failed ? <ErrorState message="Could not load your packs." retryHref="/profile/packs" /> : <Loading />}
      </>
    );
  }
  if (reveal) {
    return (
      <>
        {header}
        <Reveal key={reveal.packId} {...reveal} onClose={close} />
      </>
    );
  }

  return (
    <>
      {header}
      <p>
        <a href="/packs">Browse packs on sale</a>
      </p>
      {error && <p role="alert">{error}</p>}
      {packs.sealed.length === 0 && packs.opened.length === 0 && <EmptyState title="No packs yet" />}
      {packs.sealed.length > 0 && (
        <>
          <h2>Sealed</h2>
          <ul className={styles.list}>
            {packs.sealed.map((pack) => (
              <li key={pack.packId} className="card">
                <h3>{pack.name}</h3>
                <p className="muted">{cardsLabel(pack.cardCount)}, sealed</p>
                {!pack.openable && <p className="muted">Being confirmed. You can open it once that is done; this page updates by itself.</p>}
                <button
                  className="button button--primary"
                  type="button"
                  disabled={!pack.openable || !!busy}
                  aria-label={`Open ${pack.name}`}
                  onClick={() => open(pack.packId, pack.name, true)}
                >
                  {busy === pack.packId ? "Opening…" : "Open"}
                </button>
              </li>
            ))}
          </ul>
        </>
      )}
      {packs.opened.length > 0 && (
        <>
          <h2>Opened</h2>
          <ul className={styles.list}>
            {packs.opened.map((pack) => (
              <li key={pack.packId} className="card">
                <h3>{pack.name}</h3>
                <p className="muted">Opened {new Date(pack.openedAt).toLocaleDateString("en-US")}</p>
                <button
                  className="button"
                  type="button"
                  disabled={!!busy}
                  aria-label={`View cards of ${pack.name}`}
                  onClick={() => open(pack.packId, pack.name, false)}
                >
                  View cards
                </button>
              </li>
            ))}
          </ul>
        </>
      )}
    </>
  );
}

/** A newly opened pack deals its cards face down, to be turned one at a time. */
function Reveal({ name, cards, fresh, onClose }: { name: string; cards: OpenedCard[]; fresh: boolean; onClose: () => void }) {
  const [turned, setTurned] = useState<ReadonlySet<number>>(() => new Set(fresh ? [] : cards.map((c) => c.position)));
  const hidden = cards.filter((card) => !turned.has(card.position));
  // focus follows what appears, as the button that was pressed goes away
  const heading = useRef<HTMLHeadingElement>(null);
  const [last, setLast] = useState<number>();
  useEffect(() => heading.current?.focus(), []);
  const focusLast = useCallback((element: HTMLDivElement | null) => element?.focus(), []);

  return (
    <>
      <h2 ref={heading} tabIndex={-1}>
        {name}
      </h2>
      <div className="actions">
        {hidden.length > 0 && (
          <button className="button" type="button" onClick={() => {
            setTurned(new Set(cards.map((c) => c.position)));
            heading.current?.focus();
          }}>
            Reveal all
          </button>
        )}
        <button className="button" type="button" onClick={onClose}>
          Back to my packs
        </button>
      </div>
      <p role="status">
        {hidden.length === 0
          ? `${cards.length === 1 ? "The card is" : `All ${cards.length} cards are`} revealed.`
          : `${cardsLabel(hidden.length)} to reveal.`}
      </p>
      <CollectibleGrid>
        {cards.map((card) =>
          turned.has(card.position) ? (
            <div
              key={card.position}
              className={fresh ? styles.turned : undefined}
              ref={card.position === last ? focusLast : undefined}
              role="group"
              aria-label={card.templateName ?? "Unnamed item"}
              tabIndex={-1}
            >
              <CollectibleCard
                name={card.templateName ?? "Unnamed item"}
                rarity={card.rarity}
                serial={card.serial}
                editionSize={card.editionSize}
                imageUrl={artworkUrl(card.templateId)}
              />
            </div>
          ) : (
            <button
              key={card.position}
              className={styles.back}
              type="button"
              onClick={() => {
                setTurned((current) => new Set(current).add(card.position));
                setLast(card.position);
              }}
            >
              Card {card.position}
            </button>
          ),
        )}
      </CollectibleGrid>
      {hidden.length === 0 && (
        <p className="actions">
          <Link className="button button--primary" href="/profile">
            View in My collection
          </Link>
        </p>
      )}
    </>
  );
}
