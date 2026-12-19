"use client";

import Link from "next/link";
import { useEffect, useState, type ReactNode } from "react";
import { useRouter } from "next/navigation";
import { getCurrentUser, logout } from "@/lib/auth";
import { takePacksReturn } from "@/lib/returnTo";
import { ThemeToggle } from "./ThemeToggle";
import styles from "./AppShell.module.css";

/** Only destinations that exist. The public ones first, then everything that is the collector's own. */
const DESTINATIONS = [
  { key: "packs", href: "/packs", label: "Packs on sale" },
  { key: "collections", href: "/collections", label: "Collections" },
  { key: "profile", href: "/profile", label: "Profile" },
] as const;

/** The collector's own sections, under Profile; notifications join when they are built. */
const PROFILE_SECTIONS = [
  { key: "collection", href: "/profile", label: "My collection" },
  { key: "packs", href: "/profile/packs", label: "My packs" },
  { key: "account", href: "/profile/account", label: "Account" },
] as const;

export type Destination = (typeof DESTINATIONS)[number]["key"];
export type ProfileSection = (typeof PROFILE_SECTIONS)[number]["key"];

/**
 * Layout of every page, signed in or not: a top bar, and the navigation as a bottom tab bar on a phone (within thumb
 * reach) that moves into the top bar on wider screens.
 */
export function AppShell({
  current,
  section,
  children,
}: {
  current?: Destination;
  section?: ProfileSection;
  children: ReactNode;
}) {
  const router = useRouter();
  // unknown until the stored session is read; until then the menu reads as for a collector
  const [signedIn, setSignedIn] = useState<boolean>();

  useEffect(() => {
    getCurrentUser().then(
      (user) => setSignedIn(!!user),
      () => setSignedIn(false),
    );
  }, []);

  async function signOut() {
    await logout();
    // the next person at this tab starts afresh
    takePacksReturn();
    setSignedIn(false);
    router.replace("/");
  }

  return (
    <>
      <header className={styles.bar}>
        <div className={`container ${styles.inner}`}>
          <Link className={styles.logo} href="/">
            Collectb
          </Link>
          <ThemeToggle />
          {signedIn && (
            <button className={styles.signOut} type="button" onClick={signOut}>
              Sign out
            </button>
          )}
          {/* after the button in the document: on a phone it sits at the bottom, so it comes last in tab order */}
          <nav className={styles.nav} aria-label="Main">
            {DESTINATIONS.map((destination) =>
              destination.key === "profile" && signedIn === false ? (
                <Link key={destination.key} href="/sign-in">
                  Sign in
                </Link>
              ) : (
                <Link
                  key={destination.key}
                  href={destination.href}
                  aria-current={destination.key === current ? "page" : undefined}
                >
                  {destination.label}
                </Link>
              ),
            )}
          </nav>
        </div>
      </header>
      <main className={`container page ${styles.content}`}>
        {section && (
          <nav className={styles.sections} aria-label="Profile">
            {PROFILE_SECTIONS.map((item) => (
              <Link key={item.key} href={item.href} aria-current={item.key === section ? "page" : undefined}>
                {item.label}
              </Link>
            ))}
          </nav>
        )}
        {children}
      </main>
    </>
  );
}
