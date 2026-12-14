"use client";

import type { ReactNode } from "react";
import { useRouter } from "next/navigation";
import { logout } from "@/lib/auth";
import { ThemeToggle } from "./ThemeToggle";
import styles from "./AppShell.module.css";

/** Only destinations that exist; verification joins when its page is built. */
const DESTINATIONS = [
  { key: "collection", href: "/home", label: "Collection" },
  { key: "packs", href: "/my-packs", label: "Packs" },
  { key: "profile", href: "/profile", label: "Profile" },
] as const;

export type Destination = (typeof DESTINATIONS)[number]["key"];

/**
 * Layout of the signed-in pages: a top bar, and the navigation as a bottom tab bar on a phone (within thumb reach)
 * that moves into the top bar on wider screens.
 */
export function AppShell({ current, children }: { current: Destination; children: ReactNode }) {
  const router = useRouter();

  async function signOut() {
    await logout();
    router.replace("/");
  }

  return (
    <>
      <header className={styles.bar}>
        <div className={`container ${styles.inner}`}>
          <a className={styles.logo} href="/home">
            Collectb
          </a>
          <ThemeToggle />
          <button className={styles.signOut} type="button" onClick={signOut}>
            Sign out
          </button>
          {/* after the button in the document: on a phone it sits at the bottom, so it comes last in tab order */}
          <nav className={styles.nav} aria-label="Main">
            {DESTINATIONS.map((destination) => (
              <a
                key={destination.key}
                href={destination.href}
                aria-current={destination.key === current ? "page" : undefined}
              >
                {destination.label}
              </a>
            ))}
          </nav>
        </div>
      </header>
      <main className={`container page ${styles.content}`}>{children}</main>
    </>
  );
}
