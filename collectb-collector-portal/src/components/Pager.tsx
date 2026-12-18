import Link from "next/link";
import styles from "./Pager.module.css";

/** Previous, the numbered pages and Next; the page is held in each link's address. */
export function Pager({ page, pages, href }: { page: number; pages: number; href: (page: number) => string }) {
  return (
    <nav className={styles.pager} aria-label="Pages">
      {page > 1 && (
        <Link className="button" href={href(page - 1)}>
          Previous
        </Link>
      )}
      {Array.from({ length: pages }, (_, index) => index + 1).map((number) => (
        <Link
          key={number}
          className={`button ${styles.number}`}
          href={href(number)}
          aria-label={`Page ${number}`}
          aria-current={number === page ? "page" : undefined}
        >
          {number}
        </Link>
      ))}
      {page < pages && (
        <Link className="button" href={href(page + 1)}>
          Next
        </Link>
      )}
    </nav>
  );
}

