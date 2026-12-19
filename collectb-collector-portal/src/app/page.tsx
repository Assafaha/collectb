import Link from "next/link";
import { AppShell } from "@/components/AppShell";
import { BRAND_PORTAL_URL } from "@/lib/config";
import styles from "./landing.module.css";

/**
 * Public landing page. A server component: it renders without login; only the shared top bar runs in the browser.
 * "Collect" starts the collector sign-in; "For brands" goes to the brand portal (the brand
 * application workflow, D-08, plugs in there later).
 */
export default function Landing() {
  return (
    <AppShell>
      <section className={styles.hero}>
        <h1>Collect it. Prove it. Own it.</h1>
        <p className="muted">
          Authenticated digital collectibles from the brands you love, with ownership you can verify
          independently.
        </p>
      </section>

      <section className={styles.paths} aria-label="Choose your path">
        <article className="card">
          <h2>Collect</h2>
          <p className="muted">Open your collection, check the authenticity of what you own.</p>
          <p>
            <a href="/packs">Browse packs on sale</a> · <Link href="/collections">See the collections</Link>
          </p>
          <div className="actions">
            <a className="button button--primary" href="/register">
              Create account
            </a>
            <a className="button" href="/sign-in">
              Sign in to collect
            </a>
          </div>
        </article>
        <article className="card">
          <h2>For brands</h2>
          <p className="muted">Create collections and issue authenticated collectibles to your fans.</p>
          <a className="button" href={BRAND_PORTAL_URL}>
            Go to the brand portal
          </a>
        </article>
      </section>
    </AppShell>
  );
}
