"use client";

import Link from "next/link";
import { useState, type FormEvent } from "react";
import { ApiError, saveMyNickname, type CollectorProfile } from "@/lib/api";

/** The public name in the community: chosen once, then changeable every 30 days. */
export function NicknameForm({
  profile,
  accessToken,
  onSaved,
  room,
}: {
  profile: CollectorProfile;
  accessToken: string;
  onSaved: (profile: CollectorProfile) => void;
  /** The chat room the collector came from, to lead back to. */
  room?: string | null;
}) {
  const [nickname, setNickname] = useState(profile.nickname ?? "");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [saved, setSaved] = useState(false);
  const [openedAt] = useState(() => Date.now());
  const from = profile.nicknameChangeableFrom ? new Date(profile.nicknameChangeableFrom) : null;
  const locked = from !== null && from.getTime() > openedAt;

  async function submit(event: FormEvent) {
    event.preventDefault();
    setBusy(true);
    setError(null);
    setSaved(false);
    try {
      onSaved(await saveMyNickname(accessToken, nickname.trim()));
      setSaved(true);
    } catch (e) {
      setError(e instanceof ApiError ? e.message : "Could not save your nickname. Please try again.");
    } finally {
      setBusy(false);
    }
  }

  return (
    <form id="nickname" className="card form" onSubmit={submit} aria-label="Nickname">
      <h2>Nickname</h2>
      <p className="muted">
        This is the name other people see in the community. Do not use your real name. You can change it once every 30
        days.
      </p>
      <label>
        Nickname
        <input
          name="nickname"
          value={nickname}
          onChange={(e) => setNickname(e.target.value)}
          disabled={locked}
          minLength={3}
          maxLength={20}
          pattern="[A-Za-z0-9_]+"
          title="3 to 20 letters A to Z, digits or underscores"
          autoComplete="off"
          autoCapitalize="none"
          spellCheck={false}
          required
        />
      </label>
      {locked ? (
        <p className="muted">You can change it from {from.toLocaleDateString()}.</p>
      ) : (
        <p className="muted">3 to 20 letters A to Z, digits or underscores.</p>
      )}
      {error && <p role="alert">{error}</p>}
      {saved && <p role="status">Nickname saved.</p>}
      {saved && room && <Link href={`/community/${room}`}>Back to the chat</Link>}
      {!locked && (
        <button className="button button--primary" type="submit" disabled={busy}>
          {busy ? "Saving…" : "Save nickname"}
        </button>
      )}
    </form>
  );
}
