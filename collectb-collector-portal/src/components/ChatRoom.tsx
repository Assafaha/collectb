"use client";

import Link from "next/link";
import { useRouter } from "next/navigation";
import { useCallback, useEffect, useLayoutEffect, useRef, useState, type FormEvent, type KeyboardEvent } from "react";
import {
  acceptRules,
  ChatError,
  deleteMessage,
  getChanges,
  getHistory,
  getRoom,
  MAX_LENGTH,
  merge,
  sendMessage,
  type ChatMessage,
  type RoomDetail,
} from "@/lib/chat";
import { leaveIfSignedOut } from "@/lib/useSession";
import { ChatRules } from "./ChatRules";
import { ReportForm, type Outcome } from "./ReportForm";
import styles from "./ChatRoom.module.css";

export const POLL_MS = 4_000;
/** After a quiet while the room is asked less often. */
export const QUIET_POLL_MS = 15_000;
const QUIET_AFTER_MS = 60_000;

const words = (failure: unknown) =>
  failure instanceof ChatError ? failure.message : "Something went wrong. Please try again.";

/** The time alone for today, with the date otherwise. */
function when(iso: string): string {
  const at = new Date(iso);
  const today = at.toDateString() === new Date().toDateString();
  return at.toLocaleString([], today ? { timeStyle: "short" } : { dateStyle: "short", timeStyle: "short" });
}

/** One brand's room: the messages, kept up to date by asking for changes, and the box to write in. */
export function ChatRoom({
  initial,
  history,
  accessToken,
}: {
  initial: RoomDetail;
  history: { items: ChatMessage[]; cursor: number; more: boolean };
  accessToken: string;
}) {
  const { brandId } = initial;
  const router = useRouter();
  const [room, setRoom] = useState(initial);
  const [messages, setMessages] = useState(history.items);
  const [older, setOlder] = useState(history.more);
  const [loadingOlder, setLoadingOlder] = useState(false);
  const [problem, setProblem] = useState<string | null>(null);
  const [offline, setOffline] = useState(false);
  const [unseen, setUnseen] = useState(false);
  const [reporting, setReporting] = useState<ChatMessage | null>(null);
  const [notice, setNotice] = useState<Outcome | null>(null);
  /** Messages reported during this visit. */
  const [reported, setReported] = useState<ReadonlySet<string>>(new Set());
  const [blockedSomebody, setBlockedSomebody] = useState(false);
  const list = useRef<HTMLDivElement>(null);
  const atEnd = useRef(true);
  /** Where the loaded history starts. Not the first message shown: a restored one can be much older. */
  const from = useRef(history.items[0]?.position);
  /** Distance from the end to keep when older messages are put in above. */
  const keep = useRef<number | null>(null);
  const cursor = useRef(history.cursor);
  /** Kept, because an older page asked for before a deletion can arrive after it. */
  const deleted = useRef(new Set<string>());
  /** Goes up when somebody is blocked: answers asked for before that may still hold their messages. */
  const round = useRef(0);
  const token = useRef(accessToken);

  useEffect(() => {
    token.current = accessToken;
  }, [accessToken]);

  useLayoutEffect(() => {
    const box = list.current;
    if (!box) return;
    if (keep.current !== null) box.scrollTop = box.scrollHeight - keep.current;
    else if (atEnd.current) box.scrollTop = box.scrollHeight;
    keep.current = null;
  }, [messages]);

  // a phone's keyboard, or styles that arrive late, change the height: whoever was at the end stays there
  useEffect(() => {
    const box = list.current;
    if (!box) return;
    const observer = new ResizeObserver(() => {
      if (atEnd.current) box.scrollTop = box.scrollHeight;
    });
    observer.observe(box);
    return () => observer.disconnect();
  }, []);

  const refreshRoom = useCallback(() => getRoom(token.current, brandId).then(setRoom), [brandId]);

  // what was missing may have been added in another tab
  const waiting = room.refusal !== null;
  useEffect(() => {
    if (!waiting) return;
    const look = () => {
      if (!document.hidden) refreshRoom().catch(() => {});
    };
    document.addEventListener("visibilitychange", look);
    return () => document.removeEventListener("visibilitychange", look);
  }, [waiting, refreshRoom]);

  useEffect(() => {
    let stopped = false;
    let timer: ReturnType<typeof setTimeout> | undefined;
    let asking = false;
    let lastNews = Date.now();

    async function ask() {
      clearTimeout(timer);
      if (stopped || asking || document.hidden) return;
      asking = true;
      try {
        let page;
        do {
          const asked = round.current;
          page = await getChanges(token.current, brandId, cursor.current);
          if (stopped) return;
          if (asked !== round.current) continue;
          cursor.current = page.cursor;
          const { items } = page;
          if (items.length > 0) {
            lastNews = Date.now();
            for (const message of items) {
              if (message.deleted) deleted.current.add(message.messageId);
              else deleted.current.delete(message.messageId);
            }
            setMessages((shown) => merge(shown, items));
            if (!atEnd.current && items.some((message) => !message.deleted && !message.mine)) setUnseen(true);
          }
        } while (page.more);
        setOffline(false);
      } catch (failure) {
        if (stopped) return;
        leaveIfSignedOut(failure, router);
        // the account or the room changed: say so, and stop asking
        if (failure instanceof ChatError && (failure.status === 403 || failure.status === 404)) {
          stopped = true;
          setProblem(failure.status === 404 ? "This room is not open any more." : failure.message);
          return;
        }
        setOffline(true);
      } finally {
        asking = false;
        if (!stopped) timer = setTimeout(ask, Date.now() - lastNews > QUIET_AFTER_MS ? QUIET_POLL_MS : POLL_MS);
      }
    }

    timer = setTimeout(ask, POLL_MS);
    document.addEventListener("visibilitychange", ask);
    return () => {
      stopped = true;
      clearTimeout(timer);
      document.removeEventListener("visibilitychange", ask);
    };
  }, [brandId, router]);

  function toEnd() {
    atEnd.current = true;
    setUnseen(false);
    if (list.current) list.current.scrollTop = list.current.scrollHeight;
  }

  function scrolled() {
    const box = list.current;
    if (!box) return;
    atEnd.current = box.scrollHeight - box.scrollTop - box.clientHeight < 40;
    if (atEnd.current) setUnseen(false);
  }

  async function loadOlder() {
    setLoadingOlder(true);
    setProblem(null);
    try {
      const asked = round.current;
      const page = await getHistory(token.current, brandId, from.current);
      if (asked !== round.current) return;
      const box = list.current;
      if (box) keep.current = box.scrollHeight - box.scrollTop;
      from.current = page.items[0]?.position ?? from.current;
      const present = page.items.filter((message) => !deleted.current.has(message.messageId));
      setMessages((shown) => merge(shown, present));
      setOlder(page.more);
    } catch (failure) {
      setProblem(words(failure));
    } finally {
      setLoadingOlder(false);
    }
  }

  /** Starts the list afresh without the person who was blocked: who wrote what is known to the server only. */
  async function reload() {
    // a later block starts a list of its own, and this one is then too old
    const asked = ++round.current;
    try {
      const page = await getHistory(token.current, brandId);
      if (asked !== round.current) return;
      round.current++;
      cursor.current = page.cursor;
      from.current = page.items[0]?.position;
      setMessages(page.items);
      setOlder(page.more);
    } catch {
      if (asked === round.current) setProblem("They are blocked. Reload the page to hide their messages.");
    }
  }

  function doneReporting(messageId: string, outcome: Outcome) {
    // another one may have been opened while this was being sent
    setReporting((now) => (now?.messageId === messageId ? null : now));
    setNotice(outcome);
    if (outcome.reported) setReported((before) => new Set(before).add(messageId));
    if (outcome.blocked) {
      setBlockedSomebody(true);
      reload();
    }
    // the button that was pressed is gone
    if (reporting?.messageId === messageId) list.current?.focus();
  }

  function cancelReporting(messageId: string) {
    setReporting(null);
    // back to where the form was opened, unless the message is gone by now
    (document.getElementById(`report-${messageId}`) ?? list.current)?.focus();
  }

  async function remove(message: ChatMessage) {
    if (!window.confirm("Delete this message for everybody?")) return;
    setProblem(null);
    try {
      await deleteMessage(token.current, brandId, message.messageId);
      deleted.current.add(message.messageId);
      setMessages((shown) => merge(shown, [{ ...message, deleted: true }]));
      list.current?.focus();
    } catch (failure) {
      setProblem(words(failure));
    }
  }

  return (
    <section aria-label={`${room.brandName} chat`}>
      <div className={styles.frame}>
        {/* focusable, so that it can be scrolled with the keyboard */}
        <div className={styles.list} ref={list} onScroll={scrolled} role="log" aria-label="Messages" tabIndex={0}>
          {older && (
            <button className="button" type="button" onClick={loadOlder} disabled={loadingOlder}>
              {loadingOlder ? "Loading…" : "Show older messages"}
            </button>
          )}
          {messages.length === 0 && <p className="muted">{blockedSomebody ? "No messages to show." : `No messages yet.${room.refusal === null ? " Say hello." : ""}`}</p>}
          {messages.map((message) => (
            <article key={message.messageId} className={message.mine ? styles.mine : styles.message}>
              <header>
                <strong>{message.formerCollector ? "Former collector" : message.nickname}</strong>
                {message.mine && <span className={styles.hidden}> (you)</span>}{" "}
                <time className="muted" dateTime={message.createdAt}>
                  {when(message.createdAt)}
                </time>
                {reported.has(message.messageId) && <span className="muted"> Reported</span>}
                {!message.mine && (
                  <button
                    id={`report-${message.messageId}`}
                    className={styles.action}
                    type="button"
                    onClick={() => {
                      setNotice(null);
                      setReporting(message);
                    }}
                  >
                    Report or block{" "}
                    <span className={styles.hidden}>message: {message.text}</span>
                  </button>
                )}
                {message.mine && (
                  <button className={styles.action} type="button" onClick={() => remove(message)}>
                    Delete{" "}
                    <span className={styles.hidden}>message: {message.text}</span>
                  </button>
                )}
              </header>
              <p dir="auto">{message.text}</p>
            </article>
          ))}
        </div>
        {unseen && (
          <button className={`button button--primary ${styles.unseen}`} type="button" onClick={toEnd}>
            New messages
          </button>
        )}
      </div>
      {offline && <p role="status">No connection. Trying again…</p>}
      {problem && <p role="alert">{problem}</p>}
      {notice && (
        <p role="status">
          {notice.text}
          {notice.blocked && (
            <>
              {" "}
              <Link href="/profile/account#blocked">Undo it on your Account page</Link>
            </>
          )}
        </p>
      )}
      {reporting && (
        <div className={styles.writing}>
          <ReportForm
            key={reporting.messageId}
            message={reporting}
            brandId={brandId}
            token={token}
            onDone={(outcome) => doneReporting(reporting.messageId, outcome)}
            onCancel={() => cancelReporting(reporting.messageId)}
          />
        </div>
      )}
      {/* hidden, not removed: it may hold a message that is half written */}
      <div className={styles.writing} hidden={reporting !== null}>
        <Writing
          room={room}
          token={token}
          onSent={(message) => {
            atEnd.current = true;
            setUnseen(false);
            setMessages((shown) => merge(shown, [message]));
          }}
          onRoomChanged={refreshRoom}
        />
      </div>
    </section>
  );
}

/** The box to write in, or the one thing that is missing before it can be used. */
function Writing({
  room,
  token,
  onSent,
  onRoomChanged,
}: {
  room: RoomDetail;
  token: { current: string };
  onSent: (message: ChatMessage) => void;
  onRoomChanged: () => Promise<void>;
}) {
  const [text, setText] = useState("");
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string | null>(null);
  /** Kept while the text is the same, so a retry after a lost answer is not a second message. */
  const attempt = useRef<{ id: string; text: string } | null>(null);
  const length = [...text].length;

  async function run(action: () => Promise<void>) {
    setBusy(true);
    setError(null);
    try {
      await action();
    } catch (failure) {
      setError(words(failure));
      // something changed since the page was loaded: show what is missing now
      if (failure instanceof ChatError && failure.status === 409) await onRoomChanged().catch(() => {});
    } finally {
      setBusy(false);
    }
  }

  function send(event?: FormEvent) {
    event?.preventDefault();
    if (busy || !text.trim() || length > MAX_LENGTH) return;
    if (attempt.current?.text !== text) attempt.current = { id: crypto.randomUUID(), text };
    const { id } = attempt.current;
    run(async () => {
      onSent(await sendMessage(token.current, room.brandId, id, text));
      attempt.current = null;
      // what was typed while it was being sent is the next message
      setText((now) => (now === text ? "" : now));
    });
  }

  function key(event: KeyboardEvent) {
    // Enter sends, Shift+Enter is a new line; not while an input method is composing a word
    if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault();
      send();
    }
  }

  const alert = error && (
    <p id="chat-error" role="alert" className={styles.error}>
      {error}
    </p>
  );
  const account = (part: string) => `/profile/account?room=${room.brandId}#${part}`;

  switch (room.refusal) {
    case "ROOM_READ_ONLY":
      return <p className="card">This room is read-only for now. You can still read it.</p>;
    case "MUTED":
      return <p className="card">You are muted in this room for now. You can still read it.</p>;
    case "BIRTH_DATE_MISSING":
      return (
        <p className="card">
          To write here, <Link href={account("details")}>add your birth date</Link>. You must be 13 or older. Other collectors do not see it.
        </p>
      );
    case "NICKNAME_MISSING":
      return (
        <p className="card">
          To write here, <Link href={account("nickname")}>choose a nickname</Link>. It is the only thing others see about you.
        </p>
      );
    case "RULES_NOT_ACCEPTED":
      return (
        <div className="card">
          <h2>Community rules</h2>
          <ChatRules />
          {alert}
          <button
            className="button button--primary"
            type="button"
            disabled={busy}
            onClick={() =>
              run(async () => {
                await acceptRules(token.current);
                await onRoomChanged();
                document.getElementById("chat-text")?.focus();
              })
            }
          >
            Accept and join in
          </button>
        </div>
      );
    case null:
      return (
        <form className={styles.write} onSubmit={send}>
          <label htmlFor="chat-text">Your message</label>
          <div className={styles.line}>
            <textarea
              id="chat-text"
              rows={2}
              value={text}
              onChange={(event) => {
                setText(event.target.value);
                setError(null);
              }}
              onKeyDown={key}
              aria-invalid={error !== null}
              aria-describedby={error ? "chat-error chat-hint" : "chat-hint"}
            />
            <button className="button button--primary" type="submit" disabled={busy || !text.trim() || length > MAX_LENGTH}>
              {busy ? "Sending…" : "Send"}
            </button>
          </div>
          <p id="chat-hint" className="muted">
            {length > MAX_LENGTH - 100
              ? `${length} of ${MAX_LENGTH} characters`
              : "Everybody in the community can read this. No links or contact details."}
          </p>
          {alert}
          <details>
            <summary>Community rules</summary>
            <ChatRules />
          </details>
        </form>
      );
  }
}
