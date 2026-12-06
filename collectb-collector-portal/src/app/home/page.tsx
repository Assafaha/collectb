"use client";

import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { getCurrentUser, logout } from "@/lib/auth";
import { getMe, type Me } from "@/lib/api";
import { BRAND_PORTAL_URL } from "@/lib/config";
import { decidePortal, LAST_PORTAL_KEY } from "@/lib/portal";

/** Authenticated home. The collection, packs and passports arrive with the later R-xx tasks. */
export default function Home() {
  const router = useRouter();
  const [me, setMe] = useState<Me | null>(null);

  useEffect(() => {
    (async () => {
      const user = await getCurrentUser();
      if (!user) {
        router.replace("/sign-in");
        return;
      }
      const profile = await getMe(user.access_token);
      // A brand-only visitor who opened this URL directly belongs in the brand portal.
      if (decidePortal(profile.roles, localStorage.getItem(LAST_PORTAL_KEY)).kind === "brand") {
        window.location.replace(BRAND_PORTAL_URL);
        return;
      }
      setMe(profile);
    })().catch(() => router.replace("/sign-in"));
  }, [router]);

  async function signOut() {
    await logout();
    router.replace("/");
  }

  if (!me) {
    return (
      <main className="container" style={{ paddingTop: "var(--space-12)" }}>
        <p className="muted">Loading…</p>
      </main>
    );
  }

  return (
    <main className="container" style={{ paddingTop: "var(--space-8)" }}>
      <h1>Welcome, {me.displayName}</h1>
      <p className="muted">Your collection will appear here.</p>
      <button className="button" onClick={signOut}>
        Sign out
      </button>
    </main>
  );
}
