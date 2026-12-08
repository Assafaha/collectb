import type { ReactNode } from "react";
import styles from "./states.module.css";

/** The three things a page shows instead of its content. Every data page uses these, so they read the same. */

export function Loading({ label = "Loading…" }: { label?: string }) {
  return (
    <p className={styles.loading} role="status">
      <span className={styles.spinner} aria-hidden="true" />
      {label}
    </p>
  );
}

export function EmptyState({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <div className={styles.empty}>
      <h2>{title}</h2>
      {children}
    </div>
  );
}

/** A full page load on retry, so a stale session is checked again too. */
export function ErrorState({ message, retryHref }: { message: string; retryHref: string }) {
  return (
    <div className={styles.error} role="alert">
      <p>{message}</p>
      <a className="button" href={retryHref}>
        Retry
      </a>
    </div>
  );
}
