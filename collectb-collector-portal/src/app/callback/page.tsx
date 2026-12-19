"use client";

import { useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { ErrorState, Loading } from "@/components/states";
import { getUserManager } from "@/lib/auth";
import { getMe } from "@/lib/api";
import { BRAND_PORTAL_URL } from "@/lib/config";
import { takePacksReturn } from "@/lib/returnTo";
import { decidePortal, LAST_PORTAL_KEY } from "@/lib/portal";

/** OIDC redirect target: exchanges the code, then routes the user to the right portal. Silent renewals end here too. */
export default function Callback() {
  const router = useRouter();
  const started = useRef(false);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    if (started.current) return; // the code can be exchanged only once (React strict mode runs effects twice)
    started.current = true;
    if (window.self !== window.top) {
      // the hidden renewal frame: hand the response to the page that opened it, which does the code exchange
      getUserManager()
        .signinSilentCallback()
        .catch(() => {});
      return;
    }
    (async () => {
      const user = await getUserManager().signinRedirectCallback();
      const me = await getMe(user.access_token);
      const decision = decidePortal(me.roles, localStorage.getItem(LAST_PORTAL_KEY));
      if (decision.kind === "brand") {
        // without a collector role this is told, not done to them; who has one chose the brand portal before
        if (me.roles.includes("COLLECTOR")) window.location.replace(BRAND_PORTAL_URL);
        else router.replace("/brand-account");
      } else if (decision.kind === "choose") {
        router.replace("/choose-portal");
      } else {
        router.replace(takePacksReturn() ?? "/profile");
      }
    })().catch(() => setError("Sign-in failed. Please try again."));
  }, [router]);

  return (
    <main className="container page">
      {error ? <ErrorState message={error} retryHref="/sign-in" /> : <Loading label="Signing you in…" />}
    </main>
  );
}
