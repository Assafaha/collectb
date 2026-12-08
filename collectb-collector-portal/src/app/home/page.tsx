"use client";

import { useRouter } from "next/navigation";
import { logout } from "@/lib/auth";
import { useSession } from "@/lib/useSession";

/** Authenticated home. The collection, packs and passports arrive with the later R-xx tasks. */
export default function Home() {
  const router = useRouter();
  const session = useSession();

  async function signOut() {
    await logout();
    router.replace("/");
  }

  if (!session) {
    return (
      <main className="container page">
        <p className="muted">Loading…</p>
      </main>
    );
  }

  return (
    <main className="container page">
      <h1>Welcome, {session.me.displayName}</h1>
      <p className="muted">Your collection will appear here.</p>
      <div className="actions">
        <a className="button button--primary" href="/profile">
          My profile
        </a>
        <button className="button" onClick={signOut}>
          Sign out
        </button>
      </div>
    </main>
  );
}
