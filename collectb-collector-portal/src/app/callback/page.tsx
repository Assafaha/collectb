"use client";

import { useEffect, useRef, useState } from "react";
import { useRouter } from "next/navigation";
import { getUserManager } from "@/lib/auth";
import { getMe } from "@/lib/api";
import { BRAND_PORTAL_URL } from "@/lib/config";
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
        window.location.replace(BRAND_PORTAL_URL);
      } else if (decision.kind === "choose") {
        router.replace("/choose-portal");
      } else {
        router.replace("/home");
      }
    })().catch(() => setError("Sign-in failed. Please try again."));
  }, [router]);

  return (
    <main className="container" style={{ paddingTop: "var(--space-12)" }}>
      {error ? (
        <p role="alert">
          {error} <a href="/sign-in">Retry</a>
        </p>
      ) : (
        <p className="muted">Signing you in…</p>
      )}
    </main>
  );
}
