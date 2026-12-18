import { AppShell } from "@/components/AppShell";
import { BRAND_PORTAL_URL } from "@/lib/config";

/** Where an account with brand roles and no collector role ends up here: told why, not sent away unasked. */
export default function BrandAccount() {
  return (
    <AppShell>
      <h1>This is a brand or staff account</h1>
      <p>It has no collection or packs of its own, so there is no Profile for it here.</p>
      <p className="muted">
        To collect, sign out and use a collector account. You can still browse the packs on sale and the collections.
      </p>
      <p>
        <a className="button button--primary" href={BRAND_PORTAL_URL}>
          Go to the brand portal
        </a>
      </p>
    </AppShell>
  );
}
