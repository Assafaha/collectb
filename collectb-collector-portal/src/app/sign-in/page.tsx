"use client";

import { useEffect, useState } from "react";
import { login } from "@/lib/auth";

/** Starts the login redirect. (Not /login: that path is proxied to the authorization server.) */
export default function SignIn() {
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    login().catch(() => setError("Could not start sign-in. Please try again."));
  }, []);

  return (
    <main className="container" style={{ paddingTop: "var(--space-12)" }}>
      {error ? (
        <p role="alert">
          {error} <a href="/sign-in">Retry</a>
        </p>
      ) : (
        <p className="muted">Redirecting to sign in…</p>
      )}
    </main>
  );
}
