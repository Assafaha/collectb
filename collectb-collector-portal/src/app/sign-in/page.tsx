"use client";

import { AppShell } from "@/components/AppShell";
import { useEffect, useState } from "react";
import { ErrorState, Loading } from "@/components/states";
import { login } from "@/lib/auth";

/** Starts the login redirect. (Not /login: that path is proxied to the authorization server.) */
export default function SignIn() {
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    login().catch(() => setError("Could not start sign-in. Please try again."));
  }, []);

  return (
    <AppShell>
      {error ? <ErrorState message={error} retryHref="/sign-in" /> : <Loading label="Redirecting to sign in…" />}
    </AppShell>
  );
}
