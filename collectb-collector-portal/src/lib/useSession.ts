"use client";

import { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { getCurrentUser, getUserManager } from "./auth";
import { getMe, type Me } from "./api";
import { BRAND_PORTAL_URL } from "./config";
import { decidePortal, LAST_PORTAL_KEY } from "./portal";

export interface Session {
  me: Me;
  accessToken: string;
}

/**
 * Guard for signed-in collector pages: returns null while loading, sends anonymous visitors to
 * sign-in and brand-only users (who opened a collector URL directly) to the brand portal.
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
        window.location.replace(BRAND_PORTAL_URL);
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
