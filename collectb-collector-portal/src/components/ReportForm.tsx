"use client";

import { useEffect, useRef, useState, type FormEvent } from "react";
import { blockAuthor, ChatError, reportMessage, type ChatMessage, type ReportReason } from "@/lib/chat";
import styles from "./ChatRoom.module.css";

const REASONS: [ReportReason, string][] = [
  ["SPAM", "Spam or selling"],
  ["INSULT", "Insult or bullying"],
  ["HATE", "Hate"],
  ["THREAT", "Threat or danger"],
  ["CHILD_SAFETY", "Puts a child at risk"],
  ["NICKNAME", "The nickname is not all right"],
  ["OTHER", "Something else"],
];

/** What was done, and the sentence that says so. */
export interface Outcome {
  text: string;
  reported: boolean;
  blocked: boolean;
}

const NOT_BLOCKED = "The message is gone already, so its author could not be blocked.";

/** Reporting one message, or not wanting to see its author any more. */
export function ReportForm({
  message,
  brandId,
  token,
  onDone,
  onCancel,
}: {
  message: ChatMessage;
  brandId: string;
  token: { current: string };
  onDone: (outcome: Outcome) => void;
  onCancel: () => void;
}) {
  const [reason, setReason] = useState<ReportReason | "">("");
  const [alsoBlock, setAlsoBlock] = useState(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const form = useRef<HTMLFormElement>(null);
  const name = message.formerCollector ? "this person" : message.nickname;

  // on a phone the form opens below the messages, with its buttons out of sight
  useEffect(() => {
    form.current?.scrollIntoView?.({ block: "start" });
  }, []);

  /** False when the message is gone by now: only the author of one that is shown can be blocked. */
  async function block(): Promise<boolean> {
    try {
      await blockAuthor(token.current, brandId, message.messageId);
      return true;
    } catch (failure) {
      if (failure instanceof ChatError && failure.status === 404) return false;
      throw failure;
    }
  }

  async function run(action: () => Promise<void>) {
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (failure) {
      setError(failure instanceof ChatError ? failure.message : "Something went wrong. Please try again.");
      setBusy(false);
    }
  }

  function report(event: FormEvent) {
    event.preventDefault();
    if (!reason) return;
    run(async () => {
      // the block first: the report may hide the message
      const blocked = alsoBlock && (await block());
      await reportMessage(token.current, brandId, message.messageId, reason);
      const then = blocked ? `You blocked ${name}.` : alsoBlock ? NOT_BLOCKED : "You may still see the message.";
      onDone({ text: `Thank you. Your report was sent. ${then}`, reported: true, blocked });
    });
  }

  function onlyBlock() {
    if (!window.confirm(`Block ${name}? You will not see their messages in any room. They are not told.`)) return;
    run(async () => {
      const blocked = await block();
      onDone({ text: blocked ? `You blocked ${name}.` : NOT_BLOCKED, reported: false, blocked });
    });
  }

  return (
    <form ref={form} className="card form" onSubmit={report} onKeyDown={(event) => event.key === "Escape" && !busy && onCancel()} aria-label="Report or block">
      <h2>Report or block</h2>
      <blockquote className={styles.quote} dir="auto">
        {message.text}
      </blockquote>
      <label>
        What is wrong with it?
        <select value={reason} onChange={(event) => setReason(event.target.value as ReportReason)} required autoFocus>
          <option value="">Choose a reason</option>
          {REASONS.map(([key, label]) => (
            <option key={key} value={key}>
              {label}
            </option>
          ))}
        </select>
      </label>
      {(reason === "THREAT" || reason === "CHILD_SAFETY") && (
        <p>If somebody is in danger now, call your local emergency number first.</p>
      )}
      <p className="muted">The person who wrote it is not told who reported it.</p>
      <label className={styles.check}>
        <input type="checkbox" checked={alsoBlock} onChange={(event) => setAlsoBlock(event.target.checked)} />
        Also block {name}
      </label>
      <p className="muted">If you block them, you will not see their messages in any room. They are not told.</p>
      {error && (
        <p role="alert" className={styles.error}>
          {error}
        </p>
      )}
      <button className="button button--primary" type="submit" disabled={busy}>
        Send report
      </button>
      <button className="button" type="button" onClick={onlyBlock} disabled={busy}>
        Block without reporting
      </button>
      <button className="button" type="button" onClick={onCancel} disabled={busy}>
        Cancel
      </button>
    </form>
  );
}
