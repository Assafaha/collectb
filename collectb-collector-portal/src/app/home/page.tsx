"use client";

import { AppShell } from "@/components/AppShell";
import { EmptyState, Loading } from "@/components/states";
import { useSession } from "@/lib/useSession";

/** Authenticated home: the collection. The items themselves arrive with R-15. */
export default function Home() {
  const session = useSession();

  return (
    <AppShell current="collection">
      {session ? (
        <>
          <h1>Welcome, {session.me.displayName}</h1>
          <EmptyState title="No collectibles yet">
            <p className="muted">Your collection will appear here.</p>
          </EmptyState>
        </>
      ) : (
        <Loading />
      )}
    </AppShell>
  );
}
