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
import styles from "./ChatRoom.module.css";

export const POLL_MS = 4_000;
/** After a quiet while the room is asked less often. */
export const QUIET_POLL_MS = 15_000;
const QUIET_AFTER_MS = 60_000;

const words = (failure: unknown) =>
  failure instanceof ChatError ? failure.message : "Something went wrong. Please try again.";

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
  const list = useRef<HTMLDivElement>(null);
  const atEnd = useRef(true);
  /** Distance from the end to keep when older messages are put in above. */
  const keep = useRef<number | null>(null);
  const cursor = useRef(history.cursor);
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

  const refreshRoom = useCallback(() => getRoom(token.current, brandId).then(setRoom), [brandId]);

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
          page = await getChanges(token.current, brandId, cursor.current);
          if (stopped) return;
          cursor.current = page.cursor;
          const { items } = page;
          if (items.length > 0) {
            lastNews = Date.now();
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
      const page = await getHistory(token.current, brandId, messages[0]?.position);
      const box = list.current;
      if (box) keep.current = box.scrollHeight - box.scrollTop;
      setMessages((shown) => merge(shown, page.items));
      setOlder(page.more);
    } catch (failure) {
      setProblem(words(failure));
    } finally {
      setLoadingOlder(false);
    }
  }

  async function remove(message: ChatMessage) {
    if (!window.confirm("Delete this message for everybody?")) return;
    setProblem(null);
    try {
      await deleteMessage(token.current, brandId, message.messageId);
      setMessages((shown) => merge(shown, [{ ...message, deleted: true }]));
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
          {messages.length === 0 && <p className="muted">No messages yet.</p>}
          {messages.map((message) => (
            <article key={message.messageId} className={message.mine ? styles.mine : styles.message}>
              <header>
                <strong>{message.formerCollector ? "Former collector" : message.nickname}</strong>
                {message.mine && <span className="muted"> (you)</span>}{" "}
                <time className="muted" dateTime={message.createdAt}>
                  {new Date(message.createdAt).toLocaleString([], { dateStyle: "short", timeStyle: "short" })}
                </time>
                {message.mine && (
                  <button className={styles.delete} type="button" onClick={() => remove(message)}>
                    Delete<span className={styles.hidden}> message: {message.text}</span>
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
      setText("");
    });
  }

  function key(event: KeyboardEvent) {
    // Enter sends, Shift+Enter is a new line; not while an input method is composing a word
    if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault();
      send();
    }
  }

  const alert = error && <p role="alert">{error}</p>;

  switch (room.refusal) {
    case "ROOM_READ_ONLY":
      return <p className="card">This room is read-only for now. You can still read it.</p>;
    case "BIRTH_DATE_MISSING":
      return (
        <p className="card">
          To write here, <Link href="/profile/account">add your birth date</Link>. You must be 13 or older. Nobody else sees it.
        </p>
      );
    case "NICKNAME_MISSING":
      return (
        <p className="card">
          To write here, <Link href="/profile/account">choose a nickname</Link>. It is the only thing others see about you.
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
          <textarea
            id="chat-text"
            rows={2}
            value={text}
            onChange={(event) => setText(event.target.value)}
            onKeyDown={key}
            aria-describedby="chat-hint"
          />
          <p id="chat-hint" className="muted">
            {length > MAX_LENGTH - 100
              ? `${length} of ${MAX_LENGTH} characters`
              : "Everybody in the community can read this. No links or contact details."}
          </p>
          {alert}
          <button className="button button--primary" type="submit" disabled={busy || !text.trim() || length > MAX_LENGTH}>
            {busy ? "Sending…" : "Send"}
          </button>
          <details>
            <summary>Community rules</summary>
            <ChatRules />
          </details>
        </form>
      );
  }
}
