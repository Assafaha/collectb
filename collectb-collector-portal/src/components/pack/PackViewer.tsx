"use client";

import { useEffect, useRef, useState, useSyncExternalStore, type MouseEvent, type PointerEvent } from "react";
import type { PublicPack } from "@/lib/packs";
import { coverArt } from "./coverArt";
import { printFront } from "./packArt";
import { PackStage } from "./packStage";
import styles from "./PackViewer.module.css";

const DOUBLE_MS = 600;
const HINT_MS = 3000;
const SWIPE_PX = 45;
const CALM = "(prefers-reduced-motion: reduce)";

function watchMotion(onChange: () => void) {
  const media = window.matchMedia(CALM);
  media.addEventListener("change", onChange);
  return () => media.removeEventListener("change", onChange);
}

export interface PackViewerProps {
  packs: readonly PublicPack[];
  index: number;
  /** Which side the pack at `index` comes in from. */
  way: 1 | -1;
  onTurn: (way: 1 | -1) => void;
}

/**
 * One pack in 3D. Pressed twice it flips and is ripped open, to show what opening is like: nothing is bought, drawn or
 * told to the server, and the cards that come up are face down. A swipe turns to the next pack.
 */
export default function PackViewer({ packs, index, way, onTurn }: PackViewerProps) {
  const pack = packs[index];
  const host = useRef<HTMLDivElement>(null);
  const stage = useRef<PackStage>(null);
  const sealed = useRef<HTMLButtonElement>(null);
  const [flat, setFlat] = useState(false);
  const [ready, setReady] = useState(false);
  const [ripping, setRipping] = useState(false);
  const [opened, setOpened] = useState(false);
  const [once, setOnce] = useState(false);
  const calm = useSyncExternalStore(watchMotion, () => window.matchMedia(CALM).matches, () => false);

  // a different pack is a sealed one
  const [shown, setShown] = useState(pack.packId);
  if (shown !== pack.packId) {
    setShown(pack.packId);
    setRipping(false);
    setOpened(false);
  }

  useEffect(() => {
    let made: PackStage;
    try {
      made = new PackStage(host.current!, {
        calm,
        artFor: coverArt,
        onLoading: () => setReady(false),
        onReady: () => setReady(true),
        onOpened: () => {
          setRipping(false);
          setOpened(true);
        },
      });
    } catch {
      // no WebGL here: the front of the pack is shown as a picture instead
      // eslint-disable-next-line react-hooks/set-state-in-effect
      setFlat(true);
      return;
    }
    stage.current = made;
    return () => {
      stage.current = null;
      made.dispose();
      setOpened(false);
      setRipping(false);
    };
  }, [calm]);

  useEffect(() => {
    void stage.current?.show(packs, index, way);
  }, [packs, index, way, calm]);

  useEffect(() => {
    if (!once) return;
    const timer = setTimeout(() => setOnce(false), HINT_MS);
    return () => clearTimeout(timer);
  }, [once]);

  useEffect(() => {
    if (!flat) return;
    let gone = false;
    const element = host.current!;
    void coverArt(pack).then((art) => {
      if (gone) return;
      element.replaceChildren(printFront(pack, art).ink);
      setReady(true);
    });
    return () => {
      gone = true;
    };
  }, [flat, pack]);

  // "Seal it again" goes away once pressed, or when another pack is turned to: focus goes back to the pack
  const sealHasFocus = useRef(false);
  useEffect(() => {
    if (opened || !sealHasFocus.current) return;
    sealHasFocus.current = false;
    sealed.current?.focus();
  }, [opened]);

  const pressedAt = useRef(-Infinity);
  const swipe = useRef<{ x: number; y: number } | null>(null);
  const swiped = useRef(false);

  function rip() {
    if (stage.current?.rip()) setRipping(!calm);
  }

  function press(event: MouseEvent) {
    // a swipe may end in a click; a key press never belongs to one
    const afterSwipe = swiped.current && event.detail !== 0;
    swiped.current = false;
    if (afterSwipe) return;
    // the keyboard and screen readers press once: there is no double press to ask of them
    const twice = event.detail === 0 || event.timeStamp - pressedAt.current < DOUBLE_MS;
    pressedAt.current = twice ? -Infinity : event.timeStamp;
    setOnce(!twice);
    if (twice) rip();
    else stage.current?.nudge();
  }

  function lean(event: PointerEvent<HTMLElement>) {
    if (event.pointerType !== "mouse") return;
    const box = event.currentTarget.getBoundingClientRect();
    stage.current?.lean(
      ((event.clientX - box.left) / box.width) * 2 - 1,
      ((event.clientY - box.top) / box.height) * 2 - 1,
    );
  }

  function letGo(event: PointerEvent) {
    const from = swipe.current;
    swipe.current = null;
    if (!from || packs.length < 2) return;
    const dx = event.clientX - from.x;
    if (Math.abs(dx) < SWIPE_PX || Math.abs(dx) < Math.abs(event.clientY - from.y)) return;
    swiped.current = true;
    onTurn(dx < 0 ? 1 : -1);
  }

  return (
    <div className={styles.viewer}>
      <div className={styles.scene}>
        <div ref={host} className={flat ? styles.flat : styles.host} aria-hidden="true" />
        {!ready && <span className={styles.loading}>Loading the pack…</span>}
        {!flat && (
          <button
            ref={sealed}
            type="button"
            className={styles.press}
            aria-label={`${pack.name}, ${opened ? "ripped open, a preview" : ripping ? "being ripped open" : "sealed pack. Try ripping it open"}`}
            aria-disabled={ripping || opened}
            onClick={press}
            onPointerDown={(event) => {
              swiped.current = false;
              swipe.current = { x: event.clientX, y: event.clientY };
            }}
            onPointerUp={letGo}
            onPointerCancel={() => (swipe.current = null)}
            onPointerMove={lean}
            onPointerLeave={() => stage.current?.lean(0, 0)}
          />
        )}
      </div>
      {!flat && (
        <div className={styles.caption}>
          <p role="status">
            {opened
              ? "Just a preview: nothing was bought."
              : ripping
                ? "Ripping it open…"
                : once
                  ? "Once more, quickly, to rip it open."
                  : "Press the pack twice to try ripping it open."}
          </p>
          {opened && (
            <button
              type="button"
              className="button"
              onClick={() => {
                stage.current?.seal();
                setOpened(false);
              }}
              onFocus={() => (sealHasFocus.current = true)}
              onBlur={() => (sealHasFocus.current = false)}
            >
              Seal it again
            </button>
          )}
        </div>
      )}
    </div>
  );
}
