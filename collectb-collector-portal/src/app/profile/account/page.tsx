"use client";

import Link from "next/link";
import { useEffect, useState, type FormEvent } from "react";
import { AppShell } from "@/components/AppShell";
import { BlockedPeople } from "@/components/BlockedPeople";
import { Breadcrumbs } from "@/components/Breadcrumbs";
import { CollectorCode } from "@/components/CollectorCode";
import { NicknameForm } from "@/components/NicknameForm";
import { EmptyState, ErrorState, Loading } from "@/components/states";
import { ApiError, getMyCollectorProfile, saveMyDetails, type CollectorProfile } from "@/lib/api";
import { COMMUNITY_ENABLED } from "@/lib/config";
import { COUNTRIES, US_REGIONS, countryName } from "@/lib/places";
import { packsReturn } from "@/lib/returnTo";
import { useSession } from "@/lib/useSession";

type State =
  | { kind: "loading" }
  | { kind: "ready"; profile: CollectorProfile }
  | { kind: "none" }
  | { kind: "error" };

/** One line on where the collector stands. The age and place checks themselves happen at checkout. */
function standing(profile: CollectorProfile): string {
  if (profile.accountStatus === "SUSPENDED") return "Your account is suspended. You cannot buy packs.";
  if (profile.accountStatus === "CLOSED") return "Your account is closed. You cannot buy packs.";
  if (profile.accountStatus === "UNDER_REVIEW" || profile.eligibilityStatus === "UNDER_REVIEW") {
    return "Your account is under review. Buying may not be possible until it is done.";
  }
  if (profile.eligibilityStatus === "INELIGIBLE") return "Your account cannot buy packs at the moment.";
  if (!profile.birthDate || !profile.country) return "Add your birth date and country to buy packs.";
  if (profile.country === "US" && !profile.region) return "Choose your state to buy packs.";
  return "Your details are saved. They are checked when you buy.";
}

/** Birth date (once) and place: what the age and location checks at checkout read. */
function DetailsForm({ profile, accessToken, onSaved, room }: { profile: CollectorProfile; accessToken: string; onSaved: (p: CollectorProfile) => void; room: string | null }) {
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
    <form id="details" className="card form" onSubmit={submit} aria-label="Your details">
      <h2>Your details</h2>
      <p className="muted">Packs are sold only to adults, in places where they can be sold. Your birth date is confirmed once and cannot be changed afterwards.{COMMUNITY_ENABLED && " Writing in the community is for people aged 13 and over."}</p>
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
      {saved && room && <Link href={`/community/${room}`}>Back to the chat</Link>}
      {back && <Link href={back}>Back to the packs on sale</Link>}
      <button className="button button--primary" type="submit" disabled={busy}>
        {busy ? "Saving…" : "Save"}
      </button>
    </form>
  );
}

/** The chat room that sent the collector here (?room=), if it is one: only an id, so it cannot lead anywhere else. */
function cameFromRoom(): string | null {
  const room = new URLSearchParams(window.location.search).get("room");
  return room && /^[0-9a-f-]{36}$/i.test(room) ? room : null;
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

  // the forms arrive after the page, too late for the browser to go to the one in the address
  const ready = state.kind === "ready";
  useEffect(() => {
    if (ready && window.location.hash) document.getElementById(window.location.hash.slice(1))?.scrollIntoView();
  }, [ready]);
  // ready only happens in the browser, so the address can be read while rendering
  const room = ready ? cameFromRoom() : null;

  return (
    <AppShell current="profile" section="account">
      <Breadcrumbs trail={[{ label: "Profile", href: "/profile" }]} current="Account" />
      <h1>Account</h1>
      {state.kind === "loading" && <Loading />}
      {state.kind === "none" && <EmptyState title="This account has no collector profile." />}
      {state.kind === "error" && <ErrorState message="Could not load your profile." retryHref="/profile/account" />}
      {state.kind === "ready" && session && (
        <>
          <CollectorCode accessToken={session.accessToken} />
          <p>{standing(state.profile)}</p>
          <DetailsForm
            profile={state.profile}
            accessToken={session.accessToken}
            onSaved={(profile) => setState({ kind: "ready", profile })}
            room={room}
          />
          {COMMUNITY_ENABLED && (
            <NicknameForm
              profile={state.profile}
              accessToken={session.accessToken}
              onSaved={(profile) => setState({ kind: "ready", profile })}
              room={room}
            />
          )}
          {COMMUNITY_ENABLED && <BlockedPeople accessToken={session.accessToken} />}
          <dl className="card details">
            <dt>Name</dt>
            <dd>{state.profile.displayName}</dd>
            <dt>Email</dt>
            <dd>{session.me.email}</dd>
            <dt>Member since</dt>
            <dd>{new Date(state.profile.createdAt).toLocaleDateString()}</dd>
          </dl>
        </>
      )}
    </AppShell>
  );
}
