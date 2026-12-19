import Link from "next/link";
import styles from "./Breadcrumbs.module.css";

/** A step above the current page: a link, or a button where the step is a view without an address of its own. */
export type Crumb = { label: string; href: string } | { label: string; onClick: () => void };

/** Where this page sits: the steps above it, then the page itself. */
export function Breadcrumbs({ trail, current }: { trail: Crumb[]; current: string }) {
  return (
    <nav aria-label="Breadcrumb">
      <ol className={styles.trail}>
        {trail.map((crumb) => (
          <li key={crumb.label}>
            {"href" in crumb ? (
              <Link href={crumb.href}>{crumb.label}</Link>
            ) : (
              <button type="button" onClick={crumb.onClick}>
                {crumb.label}
              </button>
            )}
          </li>
        ))}
        <li aria-current="page">{current}</li>
      </ol>
    </nav>
  );
}
