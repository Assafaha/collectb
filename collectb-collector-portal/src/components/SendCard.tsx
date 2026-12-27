"use client";

import Link from "next/link";
import { useEffect, useRef, useState, type FormEvent } from "react";
import { ApiError } from "@/lib/api";
import { sendCard, type Gift } from "@/lib/gifts";
import styles from "./SendCard.module.css";

interface Props {
  adcId: string;
  /** The card is on offer already. */
  offered: boolean;
  accessToken: string;
  onSent: () => void;
}

/** Offers one card to another collector. It is theirs only once they accept. */
export function SendCard({ adcId, offered, accessToken, onSent }: Props) {
  const [open, setOpen] = useState(false);
  const [code, setCode] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const [sent, setSent] = useState<Gift>();
  const done = useRef<HTMLParagraphElement>(null);
  // one key per code, so trying again after a lost answer cannot make a second offer
  const attempt = useRef<{ code: string; key: string }>(undefined);

  // the form that had the focus is gone, so the outcome takes it
  useEffect(() => {
    if (sent) done.current?.focus();
  }, [sent]);

  // the page asks for the card again when someone comes back to it; from then on that answer counts
  useEffect(() => {
    const forget = () => setSent(undefined);
    window.addEventListener("focus", forget);
    return () => window.removeEventListener("focus", forget);
  }, []);

  async function submit(event: FormEvent) {
    event.preventDefault();
    if (attempt.current?.code !== code) attempt.current = { code, key: crypto.randomUUID() };
    setBusy(true);
    setError("");
    try {
      setSent(await sendCard(accessToken, adcId, code, attempt.current.key));
      attempt.current = undefined;
      setOpen(false);
      setCode("");
      onSent();
    } catch (failure) {
      setError(failure instanceof ApiError ? failure.message : "Could not send the card. Try again.");
    } finally {
      setBusy(false);
    }
  }

  if (sent || offered) {
    return (
      <div className={styles.send}>
        {sent && (
          <p role="status" ref={done} tabIndex={-1}>
            Offered. They have until {new Date(sent.expiresAt).toLocaleDateString()} to accept it, in Profile, Offers. Let them
            know.
          </p>
        )}
        <Link href="/profile/offers">See or cancel it in Offers</Link>
      </div>
    );
  }
  if (!open) {
    return (
      <div className={styles.send}>
        <button className="button" type="button" onClick={() => setOpen(true)}>
          Send this card
        </button>
      </div>
    );
  }
  return (
    <form className={`form ${styles.send}`} onSubmit={submit} aria-label="Send this card">
      <p className="muted">
        Ask the other collector for their code; they find it on their <strong>Account</strong> page. They have 7 days to accept
        the card, and it stays yours until they do. After that it cannot be undone.
      </p>
      <label>
        Collector code
        <input
          name="recipientCode"
          value={code}
          onChange={(e) => setCode(e.target.value)}
          placeholder="XXXX-XXXX-XXXX"
          autoComplete="off"
          autoCapitalize="characters"
          spellCheck={false}
          maxLength={40}
          aria-invalid={!!error}
          aria-describedby={error ? "send-error" : undefined}
          autoFocus
          required
        />
      </label>
      {error && (
        <p id="send-error" className={styles.error} role="alert">
          {error}
        </p>
      )}
      <button className="button button--primary" type="submit" disabled={busy}>
        {busy ? "Sending…" : "Send for free"}
      </button>
      <button className="button" type="button" onClick={() => setOpen(false)} disabled={busy}>
        Cancel
      </button>
    </form>
  );
}
