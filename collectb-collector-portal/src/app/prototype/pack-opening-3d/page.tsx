"use client";

import { useCallback, useEffect, useRef, useState, useSyncExternalStore, type CSSProperties, type KeyboardEvent } from "react";
import { CollectibleCard, CollectibleGrid } from "@/components/CollectibleCard";
import { startFrameMeter, type FrameMeter, type FrameSummary } from "@/lib/frameMeter";
import { drawPack, loadPool, pickHero, type Pool, type PrototypeCard } from "@/lib/packPrototype";
import { describeResult, type MotionMode } from "@/lib/trialResult";
import styles from "../pack-opening/page.module.css";
import PackScene from "./PackScene";

/**
 * R-12: THROWAWAY Three.js variant of the pack opening, to compare with the CSS one at /prototype/pack-opening.
 * The pack is a WebGL scene (spins, rips, fades); the fan of cards and the card reveal are the same CSS as the other
 * variant. Fake cards, nothing is bought or saved.
 */

type Phase = "loading" | "sealed" | "opening" | "fan" | "done";
type DrawnCard = PrototypeCard & { serial: number };

const FLIP_DELAY_MS = 250;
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

export default function PackOpening3dPrototype() {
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
  const timers = useRef<number[]>([]);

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
    const pending = timers.current;
    return () => {
      cancelled = true;
      pending.forEach(clearTimeout);
      meter.current?.stop();
    };
  }, []);

  // deal the cards out of the pack once the fan is on screen
  useEffect(() => {
    if (phase !== "fan") return;
    const id = requestAnimationFrame(() => requestAnimationFrame(() => setDealt(true)));
    return () => cancelAnimationFrame(id);
  }, [phase]);

  function open() {
    if (phase !== "sealed" || !pool) return;
    meter.current?.stop();
    meter.current = startFrameMeter();
    const drawn = drawPack(pool.cards).map((card) => ({
      ...card,
      serial: 1 + Math.floor(Math.random() * (card.editionSize ?? 100)),
    }));
    setCards(drawn);
    setRevealed(drawn.map(() => false));
    setSummary(null);
    setPhase(reduced ? "fan" : "opening");
  }

  const packGone = useCallback(() => setPhase("fan"), []);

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

  return (
    <main className={`container ${styles.page} ${reduced ? styles.reduced : ""}`} data-reduced={reduced}>
      <h1>Pack opening prototype (3D)</h1>
      <p className="muted">
        Throwaway Three.js trial for R-12: fake cards, nothing is bought or saved. Compare it with the CSS version.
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
            <div style={{ position: "relative", width: "min(calc(100vw - 2rem), 30rem)" }}>
              <PackScene
                title={pool?.collectionName ?? "Booster Pack"}
                heroUrl={hero?.imageUrl}
                opening={phase === "opening"}
                calm={reduced}
                onDone={packGone}
              />
              <button
                type="button"
                onClick={open}
                disabled={phase === "opening"}
                aria-label="Sealed pack. Open it"
                style={{ position: "absolute", inset: 0, background: "none", border: 0, cursor: "pointer" }}
              />
            </div>
            {phase === "sealed" && <p className="muted">Tap the pack to open it.</p>}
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
            <button type="button" className={styles.again} onClick={() => void navigator.clipboard?.writeText(result)}>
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
