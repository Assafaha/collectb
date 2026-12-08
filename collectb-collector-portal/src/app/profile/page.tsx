"use client";

import { useEffect, useState } from "react";
import { AppShell } from "@/components/AppShell";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ApiError, getMyCollectorProfile, type CollectorProfile } from "@/lib/api";
import { useSession } from "@/lib/useSession";

type State =
  | { kind: "loading" }
  | { kind: "ready"; profile: CollectorProfile }
  | { kind: "none" }
  | { kind: "error" };

/** "UNDER_REVIEW" -> "Under review". */
function label(value: string): string {
  const words = value.toLowerCase().replaceAll("_", " ");
  return words.charAt(0).toUpperCase() + words.slice(1);
}

/** The signed-in collector's own profile, read only. */
export default function Profile() {
  const session = useSession();
  const [state, setState] = useState<State>({ kind: "loading" });

  useEffect(() => {
    if (!session) return;
    getMyCollectorProfile(session.accessToken).then(
      (profile) => setState({ kind: "ready", profile }),
      (error) => {
        // 403: no collector permission; 404: the permission but no profile row. Both mean "not a collector".
        const none = error instanceof ApiError && (error.status === 403 || error.status === 404);
        setState({ kind: none ? "none" : "error" });
      },
    );
  }, [session]);

  return (
    <AppShell current="profile">
      <h1>My profile</h1>
      {state.kind === "loading" && <Loading />}
      {state.kind === "none" && <EmptyState title="This account has no collector profile." />}
      {state.kind === "error" && <ErrorState message="Could not load your profile." retryHref="/profile" />}
      {state.kind === "ready" && session && (
        <dl className="card details">
          <dt>Name</dt>
          <dd>{state.profile.displayName}</dd>
          <dt>Email</dt>
          <dd>{session.me.email}</dd>
          <dt>Account status</dt>
          <dd>{label(state.profile.accountStatus)}</dd>
          <dt>Eligibility</dt>
          <dd>{label(state.profile.eligibilityStatus)}</dd>
          <dt>Identity check</dt>
          <dd>{label(state.profile.kycStatus)}</dd>
          <dt>Onboarding</dt>
          <dd>{label(state.profile.onboardingStatus)}</dd>
          <dt>Member since</dt>
          <dd>{new Date(state.profile.createdAt).toLocaleDateString()}</dd>
        </dl>
      )}
    </AppShell>
  );
}
