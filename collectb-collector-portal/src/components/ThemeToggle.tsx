"use client";

import { useSyncExternalStore } from "react";
import { currentAppearance, setAppearance, watchAppearance } from "@/lib/theme";
import styles from "./ThemeToggle.module.css";

/** The server cannot know the appearance, so the button names its action only once in the browser. */
export function ThemeToggle() {
  const appearance = useSyncExternalStore(watchAppearance, currentAppearance, () => null);
  const next = appearance === "dark" ? "light" : "dark";

  return (
    <button
      className={styles.toggle}
      type="button"
      onClick={() => setAppearance(next)}
      aria-label={appearance ? `Switch to ${next} mode` : "Switch appearance"}
    >
      {appearance ? (next === "light" ? "Light mode" : "Dark mode") : "Appearance"}
    </button>
  );
}
