"use client";

import Link from "next/link";
import { useEffect, useState, type FormEvent } from "react";
import { AppShell } from "@/components/AppShell";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ApiError, getMyCollectorProfile, saveMyDetails, type CollectorProfile } from "@/lib/api";
import { COUNTRIES, US_REGIONS, countryName } from "@/lib/places";
import { packsReturn } from "@/lib/returnTo";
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

/** Birth date (once) and place: what the age and location checks at checkout read. */
function DetailsForm({ profile, accessToken, onSaved }: { profile: CollectorProfile; accessToken: string; onSaved: (p: CollectorProfile) => void }) {
  const [country, setCountry] = useState(profile.country ?? "US");
  const [region, setRegion] = useState(profile.region ?? "");
  const [birthDate, setBirthDate] = useState(profile.birthDate ?? "");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState(false);
  const locked = Boolean(profile.birthDate);
  // saved only happens in the browser, so the stored page can be read while rendering
  const back = saved ? packsReturn() : null;

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    setSaved(false);
    try {
      const updated = await saveMyDetails(accessToken, {
        ...(locked ? {} : { birthDate }),
        country,
        ...(country === "US" ? { region } : {}),
      });
      onSaved(updated);
      setSaved(true);
    } catch (e) {
      setError(e instanceof ApiError && (e.status === 400 || e.status === 409) ? e.message : "Could not save your details. Please try again.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form className="card form" onSubmit={submit} aria-label="Your details">
      <h2>Your details</h2>
      <p className="muted">Packs are sold only to adults, in places where they can be sold. Your birth date is confirmed once and cannot be changed afterwards.</p>
      <label>
        Birth date
        <input type="date" name="birthDate" value={birthDate} onChange={(e) => setBirthDate(e.target.value)} disabled={locked} min="1900-01-01" max={new Date().toLocaleDateString("en-CA")} required />
      </label>
      <label>
        Country
        <select name="country" value={country} onChange={(e) => setCountry(e.target.value)} required>
          {(COUNTRIES.includes(country as never) ? COUNTRIES : [...COUNTRIES, country]).map((code) => (
            <option key={code} value={code}>{countryName(code)}</option>
          ))}
        </select>
      </label>
      {country === "US" && (
        <label>
          State
          <select name="region" value={region} onChange={(e) => setRegion(e.target.value)} required>
            <option value="">Choose a state</option>
            {US_REGIONS.map(([code, name]) => (
              <option key={code} value={code}>{name}</option>
            ))}
          </select>
        </label>
      )}
      {error && <p role="alert">{error}</p>}
      {saved && <p role="status">Saved.</p>}
      {back && <Link href={back}>Back to the packs on sale</Link>}
      <button className="button button--primary" type="submit" disabled={busy}>
        {busy ? "Saving…" : "Save"}
      </button>
    </form>
  );
}

/** The signed-in collector's own profile, and the details the age and place checks read. */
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
    <AppShell current="profile" section="account">
      <Breadcrumbs trail={[{ label: "Profile", href: "/profile" }]} current="Account" />
      <h1>Account</h1>
      {state.kind === "loading" && <Loading />}
      {state.kind === "none" && <EmptyState title="This account has no collector profile." />}
      {state.kind === "error" && <ErrorState message="Could not load your profile." retryHref="/profile/account" />}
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
      {state.kind === "ready" && session && (
        <DetailsForm
          profile={state.profile}
          accessToken={session.accessToken}
          onSaved={(profile) => setState({ kind: "ready", profile })}
        />
      )}
    </AppShell>
  );
}
