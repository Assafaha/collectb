"use client";

import { AppShell } from "@/components/AppShell";
import { useState, useSyncExternalStore, type FormEvent } from "react";
import { useRouter } from "next/navigation";
import { ApiError, registerCollector } from "@/lib/api";
import { logout } from "@/lib/auth";

const neverChanges = () => () => {};

/** Public sign-up. A new account then signs in on the shared authorization server's login page. */
export default function Register() {
  const router = useRouter();
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  const [created, setCreated] = useState(false);
  // False in the pre-rendered HTML: until React owns the form, a native submit must not be possible.
  const hydrated = useSyncExternalStore(neverChanges, () => true, () => false);

  async function submit(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    setBusy(true);
    setError(null);
    try {
      await registerCollector({
        displayName: String(form.get("displayName")).trim(),
        email: String(form.get("email")).trim(),
        password: String(form.get("password")),
      });
      setCreated(true);
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : "Could not create the account. Please try again.");
    } finally {
      setBusy(false);
    }
  }

  /** Ends any earlier session first, so the new account is not silently signed in as someone else. */
  async function signIn() {
    await logout();
    router.push("/sign-in");
  }

  if (created) {
    return (
      <AppShell>
        <h1>Account created</h1>
        <p className="muted">Sign in with your email and password to continue.</p>
        <button className="button button--primary" type="button" onClick={signIn}>
          Sign in
        </button>
      </AppShell>
    );
  }

  return (
    <AppShell>
      <h1>Create your account</h1>
      <form className="card form" method="post" onSubmit={submit}>
        <label>
          Name
          <input name="displayName" autoComplete="name" required />
        </label>
        <label>
          Email
          <input name="email" type="email" autoComplete="email" required />
        </label>
        <label>
          Password (at least 8 characters)
          <input name="password" type="password" autoComplete="new-password" minLength={8} required />
        </label>
        {error && <p role="alert">{error}</p>}
        <button className="button button--primary" type="submit" disabled={busy || !hydrated}>
          {busy ? "Creating…" : "Create account"}
        </button>
      </form>
      <p className="muted">
        Already have an account? <a href="/sign-in">Sign in</a>
      </p>
    </AppShell>
  );
}
