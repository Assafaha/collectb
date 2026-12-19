"use client";

import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { getCurrentUser, getUserManager } from "./auth";
import { ApiError, getMe, type Me } from "./api";
import { BRAND_PORTAL_URL } from "./config";
import { decidePortal, LAST_PORTAL_KEY } from "./portal";

export interface Session {
  me: Me;
  accessToken: string;
}

/** A refresh that got 401: if the session cannot be renewed, nothing more will arrive, so sign in again. */
export function leaveIfSignedOut(failure: unknown, router: { replace: (href: string) => void }): void {
  if (failure instanceof ApiError && failure.status === 401) {
    getCurrentUser().then((user) => user || router.replace("/sign-in"));
  }
}

/**
 * Guard for signed-in collector pages: returns null while loading, sends anonymous visitors to
 * sign-in, and tells brand-only users why there is nothing for them here (/brand-account). A user with both roles who
 * last chose the brand portal is sent back to it.
 */
export function useSession(): Session | null {
  const router = useRouter();
  const [session, setSession] = useState<Session | null>(null);

  useEffect(() => {
    (async () => {
      const user = await getCurrentUser();
      if (!user) {
        router.replace("/sign-in");
        return;
      }
      const me = await getMe(user.access_token);
      if (decidePortal(me.roles, localStorage.getItem(LAST_PORTAL_KEY)).kind === "brand") {
        if (me.roles.includes("COLLECTOR")) window.location.replace(BRAND_PORTAL_URL);
        else router.replace("/brand-account");
        return;
      }
      setSession({ me, accessToken: user.access_token });
    })().catch(() => router.replace("/sign-in"));
  }, [router]);

  // a renewed token replaces the one the page is holding
  useEffect(
    () =>
      getUserManager().events.addUserLoaded((user) =>
        setSession((current) => current && { ...current, accessToken: user.access_token }),
      ),
    [],
  );

  return session;
}
