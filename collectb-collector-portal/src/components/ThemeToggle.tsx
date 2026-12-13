"use client";

import { useSyncExternalStore } from "react";
import { type Appearance, currentAppearance, setAppearance, watchAppearance } from "@/lib/theme";
import styles from "./ThemeToggle.module.css";

/** A sun or a moon, as in the admin portal: the appearance the button switches to. */
function Icon({ appearance }: { appearance: Appearance }) {
  return (
    <svg className={styles.icon} viewBox="0 0 24 24" aria-hidden="true" data-icon={appearance === "light" ? "sun" : "moon"}>
      {appearance === "light" ? (
        <>
          <circle cx="12" cy="12" r="4" />
          <path d="M12 2v2M12 20v2M2 12h2M20 12h2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4" />
        </>
      ) : (
        <path d="M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z" />
      )}
    </svg>
  );
}

/** The server cannot know the appearance, so the button shows its icon and names its action only in the browser. */
export function ThemeToggle() {
  const appearance = useSyncExternalStore(watchAppearance, currentAppearance, () => null);
  const next = appearance === "dark" ? "light" : "dark";
  const label = appearance ? `Switch to ${next} mode` : "Switch appearance";

  return (
    <button
      className={styles.toggle}
      type="button"
      onClick={() => setAppearance(next)}
      aria-label={label}
      title={label}
    >
      {appearance && <Icon appearance={next} />}
    </button>
  );
}
