"use client";

import { AppShell } from "@/components/AppShell";
import { useRouter } from "next/navigation";
import { BRAND_PORTAL_URL } from "@/lib/config";
import { takePacksReturn } from "@/lib/returnTo";
import { LAST_PORTAL_KEY, type Portal } from "@/lib/portal";

/** For users with both collector and brand roles: pick a portal; the choice is remembered. */
export default function ChoosePortal() {
  const router = useRouter();

  function choose(portal: Portal) {
    localStorage.setItem(LAST_PORTAL_KEY, portal);
    if (portal === "brand") {
      window.location.assign(BRAND_PORTAL_URL);
    } else {
      router.push(takePacksReturn() ?? "/profile");
    }
  }

  return (
    <AppShell>
      <h1>Where to?</h1>
      <p className="muted">Your account can use both. We will remember your choice.</p>
      <div className="actions">
        <button className="button button--primary" onClick={() => choose("collector")}>
          My collection
        </button>
        <button className="button" onClick={() => choose("brand")}>
          Brand portal
        </button>
      </div>
    </AppShell>
  );
}
