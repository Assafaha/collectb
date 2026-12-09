"use client";

import { useCallback, useEffect, useRef, useState, useSyncExternalStore } from "react";
import { CollectibleCard, CollectibleGrid } from "@/components/CollectibleCard";
import { startFrameMeter, type FrameMeter, type FrameSummary } from "@/lib/frameMeter";
import { drawPack, loadPool, PACK_SIZE, type Pool, type PrototypeCard } from "@/lib/packPrototype";
import { describeResult, type MotionMode } from "@/lib/trialResult";
import styles from "./page.module.css";

/**
 * R-12: THROWAWAY prototype of the sealed-pack opening and reveal, to try on a phone before choosing animation
 * libraries. The pack contents are fake (drawn from the public catalog when it is reachable, invented otherwise),
 * nothing is bought, saved or sent. Animation approach under test: CSS transforms and opacity only, no library.
 */

type Phase = "loading" | "sealed" | "tearing" | "revealing" | "done";
type DrawnCard = PrototypeCard & { serial: number };

/** Matches the longest tear animation in page.module.css (last piece starts at 0.24 s, body fades out by 1.05 s). */
const TEAR_MS = 1100;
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

export default function PackOpeningPrototype() {
  const [pool, setPool] = useState<Pool | null>(null);
  const [phase, setPhase] = useState<Phase>("loading");
  const [cards, setCards] = useState<DrawnCard[]>([]);
  const [index, setIndex] = useState(0);
  const [flipped, setFlipped] = useState(false);
  const [mode, setMode] = useState<MotionMode>("system");
  const [summary, setSummary] = useState<FrameSummary | null>(null);
  const meter = useRef<FrameMeter | null>(null);

  const systemReduced = useSyncExternalStore(subscribeToMotionSetting, systemPrefersReducedMotion, () => false);
  const reduced = mode === "reduce" || (mode === "system" && systemReduced);

  useEffect(() => {
    let cancelled = false;
    loadPool().then((loaded) => {
      if (cancelled) return;
      setPool(loaded);
      setPhase("sealed");
    });
    return () => {
      cancelled = true;
    };
  }, []);

  const finish = useCallback(() => {
    setSummary(meter.current?.stop() ?? null);
    meter.current = null;
    setPhase("done");
  }, []);

  useEffect(() => {
    if (phase !== "tearing") return;
    const timer = setTimeout(() => setPhase("revealing"), reduced ? 0 : TEAR_MS);
    return () => clearTimeout(timer);
  }, [phase, reduced]);

  useEffect(() => () => void meter.current?.stop(), []);

  function open() {
    if (!pool) return;
    meter.current?.stop();
    meter.current = startFrameMeter();
    setCards(drawPack(pool.cards).map((card) => ({ ...card, serial: 1 + Math.floor(Math.random() * (card.editionSize ?? 100)) })));
    setIndex(0);
    setFlipped(false);
    setSummary(null);
    setPhase("tearing");
  }

  function advance() {
    if (!flipped) {
      setFlipped(true);
    } else if (index + 1 < cards.length) {
      setIndex(index + 1);
      setFlipped(false);
    } else {
      finish();
    }
  }

  const current = cards[index];
  const result = describeResult(summary, reduced, mode, pool?.source ?? "fake");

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

        {(phase === "sealed" || phase === "tearing") && (
          <button
            type="button"
            className={`${styles.pack} ${phase === "tearing" ? styles.tearing : ""}`}
            onClick={open}
            disabled={phase === "tearing"}
            aria-label="Sealed pack. Open it"
          >
            <span className={styles.shadow} aria-hidden="true" />
            <span className={styles.burst} aria-hidden="true" />
            <span className={styles.peek} aria-hidden="true" />
            <span className={`${styles.foil} ${styles.body}`} aria-hidden="true">
              <span className={styles.sheen} />
              <span className={styles.label}>
                <span className={styles.brand}>COLLECTB</span>
                <span className={styles.medallion}>C</span>
                <span className={styles.title}>Booster Pack</span>
                <span className={styles.count}>{PACK_SIZE} cards</span>
              </span>
              <span className={styles.hint}>Tap to open</span>
            </span>
            {/* the top strip is torn off in three pieces, left to right, along the jagged edge of the pack */}
            <span className={`${styles.foil} ${styles.strip} ${styles.stripLeft}`} aria-hidden="true" />
            <span className={`${styles.foil} ${styles.strip} ${styles.stripMiddle}`} aria-hidden="true" />
            <span className={`${styles.foil} ${styles.strip} ${styles.stripRight}`} aria-hidden="true" />
          </button>
        )}

        {phase === "revealing" && current && (
          <>
            <button
              type="button"
              className={styles.cardButton}
              onClick={advance}
              data-flipped={flipped}
              data-tier={current.tier}
              aria-label={
                flipped
                  ? index + 1 < cards.length
                    ? "Next card"
                    : "Finish"
                  : `Reveal card ${index + 1} of ${cards.length}`
              }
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
            <p className="muted" role="status" aria-live="polite">
              {flipped
                ? `${current.name}, ${current.rarity}. Tap for ${index + 1 < cards.length ? "the next card" : "your cards"}.`
                : `Card ${index + 1} of ${PACK_SIZE}. Tap to reveal.`}
            </p>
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
            <button type="button" className={styles.again} onClick={() => setPhase("sealed")}>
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
    </main>
  );
}
