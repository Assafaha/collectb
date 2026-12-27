"use client";

import Link from "next/link";
import { useEffect, useState, type ReactNode } from "react";
import { useRouter } from "next/navigation";
import { getCurrentUser, logout } from "@/lib/auth";
import { COMMUNITY_ENABLED } from "@/lib/config";
import { getGifts, OFFERS_CHANGED, waitingForMe } from "@/lib/gifts";
import { getMarket, marketWaiting } from "@/lib/market";
import { takePacksReturn } from "@/lib/returnTo";
import { ThemeToggle } from "./ThemeToggle";
import styles from "./AppShell.module.css";

/** Only destinations that exist. The public ones first, then everything that is the collector's own. */
const DESTINATIONS = [
  { key: "packs", href: "/packs", label: "Packs on sale" },
  { key: "collections", href: "/collections", label: "Collections" },
  { key: "community", href: "/community", label: "Community" },
  { key: "profile", href: "/profile", label: "Profile" },
] as const;

/** The collector's own sections, under Profile; notifications join when they are built. */
const PROFILE_SECTIONS = [
  { key: "collection", href: "/profile", label: "My collection" },
  { key: "packs", href: "/profile/packs", label: "My packs" },
  { key: "offers", href: "/profile/offers", label: "Offers" },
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

  const [offers, setOffers] = useState(0);

  useEffect(() => {
    const refresh = () =>
      getCurrentUser().then(
        (user) => {
          setSignedIn(!!user);
          // the count is a hint: without it the menu still works
          if (!user) return;
          Promise.all([
            getGifts(user.access_token).then(waitingForMe, () => 0),
            getMarket(user.access_token).then(marketWaiting, () => 0),
          ]).then(([gifts, market]) => setOffers(gifts + market));
        },
        () => setSignedIn(false),
      );
    refresh();
    window.addEventListener(OFFERS_CHANGED, refresh);
    window.addEventListener("focus", refresh);
    return () => {
      window.removeEventListener(OFFERS_CHANGED, refresh);
      window.removeEventListener("focus", refresh);
    };
  }, []);

  const count = offers > 0 && (
    <>
      {" "}
      <span className={styles.count}>
        {offers}
        <span className={styles.hidden}> waiting</span>
      </span>
    </>
  );

  async function signOut() {
    await logout();
    // the next person at this tab starts afresh
    takePacksReturn();
    setSignedIn(false);
    setOffers(0);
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
            {DESTINATIONS.filter((destination) => destination.key !== "community" || COMMUNITY_ENABLED).map((destination) =>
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
                  {destination.key === "profile" && count}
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
                {item.key === "offers" && count}
              </Link>
            ))}
          </nav>
        )}
        {children}
      </main>
    </>
  );
}
