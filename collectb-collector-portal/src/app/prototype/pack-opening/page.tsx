"use client";

import {
  useCallback,
  useEffect,
  useRef,
  useState,
  useSyncExternalStore,
  type CSSProperties,
  type KeyboardEvent,
  type PointerEvent,
} from "react";
import { CollectibleCard, CollectibleGrid } from "@/components/CollectibleCard";
import { startFrameMeter, type FrameMeter, type FrameSummary } from "@/lib/frameMeter";
import { drawPack, loadPool, PACK_SIZE, pickHero, type Pool, type PrototypeCard } from "@/lib/packPrototype";
import { describeResult, type MotionMode } from "@/lib/trialResult";
import styles from "./page.module.css";

/**
 * R-12: THROWAWAY prototype of the sealed-pack opening and reveal, to try on a phone before choosing animation
 * libraries. The pack contents are fake (drawn from the public catalog when it is reachable, invented otherwise),
 * nothing is bought, saved or sent. Animation approach under test: CSS transforms and opacity only, no library.
 *
 * The pack is torn by dragging across it: the drag sets one CSS variable (--tear, 0 to 1) and the stylesheet moves
 * the pieces from it, so no React render happens per frame. A tap or Enter tears it automatically.
 */

type Phase = "loading" | "sealed" | "opening" | "fan" | "done";
type DrawnCard = PrototypeCard & { serial: number };

const AUTO_TEAR_MS = 450;
const SPRING_BACK_MS = 250;
const OPEN_MS = 650; // after the strip is off: the pack drops away
const FLIP_DELAY_MS = 250; // a picked card shows its back first, then turns over
const DRAG_START_PX = 8;
const COMPLETE_AT = 0.5; // let go past this and the tear finishes by itself
const QUERY = "(prefers-reduced-motion: reduce)";

function subscribeToMotionSetting(onChange: () => void) {
  if (typeof window.matchMedia !== "function") return () => {};
  const media = window.matchMedia(QUERY);
  media.addEventListener("change", onChange);
  return () => media.removeEventListener("change", onChange);
}

function systemPrefersReducedMotion() {
  return typeof window.matchMedia === "function" && window.matchMedia(QUERY).matches;
}

const smooth = (k: number) => k * k * (3 - 2 * k);

export default function PackOpeningPrototype() {
  const [pool, setPool] = useState<Pool | null>(null);
  const [hero, setHero] = useState<PrototypeCard | undefined>();
  const [phase, setPhase] = useState<Phase>("loading");
  const [cards, setCards] = useState<DrawnCard[]>([]);
  const [revealed, setRevealed] = useState<boolean[]>([]);
  const [selected, setSelected] = useState<number | null>(null);
  const [turned, setTurned] = useState(false);
  const [dealt, setDealt] = useState(false);
  const [mode, setMode] = useState<MotionMode>("system");
  const [summary, setSummary] = useState<FrameSummary | null>(null);

  const meter = useRef<FrameMeter | null>(null);
  const packRef = useRef<HTMLButtonElement>(null);
  const timers = useRef<number[]>([]);
  // gesture state lives in a ref: it changes on every pointer move and must not re-render the page
  const gesture = useRef({ progress: 0, raf: 0, down: false, dragging: false, moved: false, active: false, startX: 0 });
  const started = useRef(false);

  const systemReduced = useSyncExternalStore(subscribeToMotionSetting, systemPrefersReducedMotion, () => false);
  const reduced = mode === "reduce" || (mode === "system" && systemReduced);

  const later = useCallback((fn: () => void, ms: number) => {
    timers.current.push(window.setTimeout(fn, ms));
  }, []);

  useEffect(() => {
    let cancelled = false;
    loadPool().then((loaded) => {
      if (cancelled) return;
      setPool(loaded);
      setHero(pickHero(loaded.cards));
      setPhase("sealed");
    });
    const g = gesture.current;
    const pending = timers.current;
    return () => {
      cancelled = true;
      cancelAnimationFrame(g.raf);
      pending.forEach(clearTimeout);
      meter.current?.stop();
    };
  }, []);

  // deal the cards out of the pack once the fan is on screen, so they travel from the stack into their places
  useEffect(() => {
    if (phase !== "fan") return;
    const id = requestAnimationFrame(() => requestAnimationFrame(() => setDealt(true)));
    return () => cancelAnimationFrame(id);
  }, [phase]);

  function setTear(progress: number) {
    gesture.current.progress = progress;
    packRef.current?.style.setProperty("--tear", String(progress));
  }

  function animateTear(to: number, ms: number, done?: () => void) {
    const g = gesture.current;
    cancelAnimationFrame(g.raf);
    const from = g.progress;
    const t0 = performance.now();
    const step = (now: number) => {
      const k = Math.min(1, (now - t0) / ms);
      setTear(from + (to - from) * smooth(k));
      if (k < 1) g.raf = requestAnimationFrame(step);
      else done?.();
    };
    g.raf = requestAnimationFrame(step);
  }

  /** Draws the pack's cards and starts timing, once, when the person first touches the pack. */
  function begin() {
    if (started.current || !pool) return;
    started.current = true;
    meter.current?.stop();
    meter.current = startFrameMeter();
    const drawn = drawPack(pool.cards).map((card) => ({
      ...card,
      serial: 1 + Math.floor(Math.random() * (card.editionSize ?? 100)),
    }));
    setCards(drawn);
    setRevealed(drawn.map(() => false));
    setSummary(null);
    if (packRef.current) packRef.current.dataset.tearing = "true";
  }

  function openPack() {
    gesture.current.active = true;
    setPhase("opening");
    later(() => setPhase("fan"), OPEN_MS);
  }

  function tearByItself(ms: number) {
    gesture.current.active = true;
    animateTear(1, ms, openPack);
  }

  function onClick() {
    const g = gesture.current;
    if (g.moved) {
      g.moved = false; // the click that ends a drag
      return;
    }
    if (phase !== "sealed" || g.active) return;
    begin();
    if (reduced) {
      setTear(1);
      setPhase("fan");
      return;
    }
    tearByItself(AUTO_TEAR_MS);
  }

  function onPointerDown(event: PointerEvent<HTMLButtonElement>) {
    const g = gesture.current;
    if (reduced || phase !== "sealed" || g.active) return;
    g.down = true;
    g.dragging = false;
    g.moved = false;
    g.startX = event.clientX;
    event.currentTarget.setPointerCapture?.(event.pointerId);
  }

  function onPointerMove(event: PointerEvent<HTMLButtonElement>) {
    const g = gesture.current;
    if (!g.down) return;
    const dx = event.clientX - g.startX;
    if (!g.dragging) {
      if (Math.abs(dx) < DRAG_START_PX) return;
      g.dragging = true;
      g.moved = true;
      cancelAnimationFrame(g.raf);
      begin();
    }
    const width = event.currentTarget.getBoundingClientRect().width || 240;
    setTear(Math.min(1, Math.max(0, dx / (width * 0.9))));
  }

  function onPointerEnd() {
    const g = gesture.current;
    if (!g.down) return;
    g.down = false;
    if (!g.dragging) return;
    g.dragging = false;
    if (g.progress >= COMPLETE_AT) {
      tearByItself(120 + 250 * (1 - g.progress));
    } else {
      animateTear(0, SPRING_BACK_MS, () => {
        if (packRef.current) delete packRef.current.dataset.tearing;
      });
    }
  }

  function pick(index: number) {
    setSelected(index);
    if (revealed[index] || reduced) {
      setTurned(true);
    } else {
      setTurned(false);
      later(() => setTurned(true), FLIP_DELAY_MS);
    }
  }

  function putBack() {
    if (selected === null) return;
    setRevealed((current) => current.map((value, i) => (i === selected ? true : value)));
    setSelected(null);
    setTurned(false);
  }

  function onOverlayKey(event: KeyboardEvent<HTMLDivElement>) {
    if (event.key === "Escape") putBack();
  }

  function finish() {
    setSummary(meter.current?.stop() ?? null);
    meter.current = null;
    setPhase("done");
  }

  function again() {
    timers.current.forEach(clearTimeout);
    timers.current = [];
    started.current = false;
    gesture.current.active = false;
    gesture.current.progress = 0;
    setCards([]);
    setRevealed([]);
    setSelected(null);
    setTurned(false);
    setDealt(false);
    setHero(pool ? pickHero(pool.cards) : undefined);
    setPhase("sealed");
  }

  const current = selected === null ? undefined : cards[selected];
  const allRevealed = revealed.length > 0 && revealed.every(Boolean);
  const result = describeResult(summary, reduced, mode, pool?.source ?? "fake");
  const title = pool?.collectionName ?? "Booster Pack";

  return (
    <main className={`container ${styles.page} ${reduced ? styles.reduced : ""}`} data-reduced={reduced}>
      <h1>Pack opening prototype</h1>
      <p className="muted">
        Throwaway trial for R-12: fake cards, nothing is bought or saved. Open it on a phone and copy the result at the
        end.
      </p>

      <label className={styles.motion}>
        Motion
        <select value={mode} onChange={(event) => setMode(event.target.value as MotionMode)}>
          <option value="system">Follow the device setting{systemReduced ? " (reduce)" : ""}</option>
          <option value="reduce">Always reduce</option>
          <option value="full">Always full</option>
        </select>
      </label>

      <div className={styles.stage}>
        {phase === "loading" && <p role="status">Loading cards…</p>}

        {(phase === "sealed" || phase === "opening") && (
          <>
            <button
              ref={packRef}
              type="button"
              className={`${styles.pack} ${phase === "opening" ? styles.opening : ""}`}
              onClick={onClick}
              onPointerDown={onPointerDown}
              onPointerMove={onPointerMove}
              onPointerUp={onPointerEnd}
              onPointerCancel={onPointerEnd}
              disabled={phase === "opening"}
              aria-label="Sealed pack. Open it"
            >
              <span className={styles.shadow} aria-hidden="true" />
              <span className={styles.burst} aria-hidden="true" />
              <span className={styles.peek} aria-hidden="true" />
              <span className={`${styles.foil} ${styles.body}`} aria-hidden="true">
                <span className={styles.holo} />
                <span className={styles.sheen} />
                <span className={styles.brand}>COLLECTB</span>
                <span className={styles.window}>
                  {hero?.imageUrl ? (
                    // eslint-disable-next-line @next/next/no-img-element -- media URLs are signed and short-lived
                    <img className={styles.heroArt} src={hero.imageUrl} alt="" draggable={false} />
                  ) : (
                    <span className={styles.medallion}>C</span>
                  )}
                </span>
                <span className={styles.title}>{title}</span>
                <span className={styles.count}>{PACK_SIZE} cards</span>
                <span className={styles.fine}>Authenticated digital collectibles</span>
              </span>
              {/* the top strip tears off in three pieces, left to right, along the jagged edge of the pack */}
              <span className={`${styles.foil} ${styles.strip} ${styles.stripLeft}`} aria-hidden="true" />
              <span className={`${styles.foil} ${styles.strip} ${styles.stripMiddle}`} aria-hidden="true" />
              <span className={`${styles.foil} ${styles.strip} ${styles.stripRight}`} aria-hidden="true" />
            </button>
            {phase === "sealed" && <p className="muted">Drag across the top to tear it open, or tap.</p>}
          </>
        )}

        {phase === "fan" && (
          <>
            <div className={`${styles.fan} ${dealt ? styles.dealt : ""}`} role="group" aria-label="Your pack">
              {cards.map((card, i) => (
                <button
                  key={card.id}
                  type="button"
                  className={styles.fanCard}
                  style={{ "--i": i, "--n": cards.length } as CSSProperties}
                  onClick={() => pick(i)}
                  aria-label={
                    revealed[i]
                      ? `${card.name}, ${card.rarity}. Look again`
                      : `Card ${i + 1} of ${cards.length}, face down. Reveal it`
                  }
                >
                  {revealed[i] ? (
                    <CollectibleCard
                      name={card.name}
                      rarity={card.rarity}
                      serial={card.serial}
                      editionSize={card.editionSize}
                      imageUrl={card.imageUrl}
                    />
                  ) : (
                    <span className={styles.back} aria-hidden="true">
                      C
                    </span>
                  )}
                </button>
              ))}
            </div>
            <p className="muted" role="status" aria-live="polite">
              {allRevealed ? "All five revealed." : "Tap a card to turn it over."}
            </p>
            <div className={styles.actions}>
              {!allRevealed && (
                <button type="button" className={styles.secondary} onClick={() => setRevealed(cards.map(() => true))}>
                  Reveal all
                </button>
              )}
              {allRevealed && (
                <button type="button" className={styles.again} onClick={finish}>
                  See summary
                </button>
              )}
            </div>
          </>
        )}

        {phase === "done" && (
          <>
            <h2>Your pack</h2>
            <div className={styles.fullWidth}>
              <CollectibleGrid>
                {cards.map((card) => (
                  <CollectibleCard
                    key={card.id}
                    name={card.name}
                    rarity={card.rarity}
                    serial={card.serial}
                    editionSize={card.editionSize}
                    imageUrl={card.imageUrl}
                  />
                ))}
              </CollectibleGrid>
            </div>
            <button type="button" className={styles.again} onClick={again}>
              Open another pack
            </button>
            <h2>Trial result</h2>
            <p className="muted">Copy this onto the R-12 card after trying it on a mid-range phone.</p>
            <textarea className={styles.result} readOnly rows={9} value={result} aria-label="Trial result" />
            <button
              type="button"
              className={styles.again}
              onClick={() => void navigator.clipboard?.writeText(result)}
            >
              Copy result
            </button>
          </>
        )}
      </div>

      {current && (
        <div className={styles.overlay} role="dialog" aria-modal="true" aria-label="Revealed card" onKeyDown={onOverlayKey}>
          <button
            type="button"
            className={styles.bigCard}
            onClick={putBack}
            autoFocus
            data-flipped={turned}
            data-tier={current.tier}
            aria-label={turned ? `${current.name}, ${current.rarity}. Put it back` : "Turning the card over"}
          >
            <span className={styles.flip}>
              <span className={`${styles.face} ${styles.back}`} aria-hidden="true">
                C
              </span>
              <span className={`${styles.face} ${styles.front}`}>
                <CollectibleCard
                  name={current.name}
                  rarity={current.rarity}
                  serial={current.serial}
                  editionSize={current.editionSize}
                  imageUrl={current.imageUrl}
                />
              </span>
            </span>
          </button>
          <p role="status" aria-live="polite">
            {turned ? `${current.name}, ${current.rarity}. Tap to put it back.` : ""}
          </p>
        </div>
      )}
    </main>
  );
}
