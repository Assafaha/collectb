import { ApiError } from "./api";

/** Mirrors com.example.collectb.community.web.ChatController. */
export interface Room {
  brandId: string;
  brandName: string;
  /** Whether anything new may be written. */
  open: boolean;
}

/** What the collector or the room is missing before they can write. */
export type Refusal = "ROOM_READ_ONLY" | "MUTED" | "BIRTH_DATE_MISSING" | "NICKNAME_MISSING" | "RULES_NOT_ACCEPTED";

export interface RoomDetail extends Room {
  refusal: Refusal | null;
}

export interface ChatMessage {
  messageId: string;
  position: number;
  nickname: string | null;
  formerCollector: boolean;
  mine: boolean;
  text: string | null;
  createdAt: string;
  /** Not shown any more: deleted by its author, or hidden after reports. */
  deleted: boolean;
}

export interface MessagePage {
  items: ChatMessage[];
  cursor: number;
  more: boolean;
}

export const MAX_LENGTH = 500;

/** Must match ChatMessageService.RULES_VERSION; the text is in components/ChatRules. */
export const RULES_VERSION = 1;

/** A refusal with the API's reason; the message is a sentence for the collector. */
export class ChatError extends ApiError {
  constructor(
    status: number,
    readonly reason: string | null,
  ) {
    super(status, (reason && SENTENCES[reason]) || "Something went wrong. Please try again.");
  }
}

const SENTENCES: Record<string, string> = {
  NOT_A_COLLECTOR: "This account has no collector profile.",
  ACCOUNT_NOT_ACTIVE: "Your account is not active, so you cannot use the community.",
  TOO_YOUNG: "The community is for people aged 13 and over.",
  BANNED: "You are banned here, so you cannot read or write.",
  MUTED: "You are muted in this room for now. You can still read it.",
  SLOW_MODE: "This room is in slow mode. Wait 30 seconds between messages.",
  EMPTY: "Write something first.",
  TOO_LONG: `A message can have up to ${MAX_LENGTH} characters.`,
  BAD_CHARACTERS: "Your message has characters that cannot be used here.",
  CONTACT_DETAILS: "Links, email addresses and phone numbers are not allowed here.",
  BLOCKED_WORD: "Your message has a word that is not allowed here.",
  TOO_FAST: "Wait a few seconds before you send another message.",
  TOO_MANY: "You have sent many messages in a short time. Wait a few minutes.",
  ROOM_READ_ONLY: "This room is read-only for now.",
  BIRTH_DATE_MISSING: "Add your birth date to write here.",
  NICKNAME_MISSING: "Choose a nickname to write here.",
  RULES_NOT_ACCEPTED: "Accept the community rules to write here.",
  RULES_CHANGED: "The community rules have changed. Reload the page to read them.",
};

const ROOMS = "/api/v1/community/rooms";
const messagesOf = (brandId: string) => `${ROOMS}/${encodeURIComponent(brandId)}/messages`;

async function call(method: string, path: string, accessToken: string, body?: unknown): Promise<Response> {
  const response = await fetch(path, {
    method,
    headers: {
      Authorization: `Bearer ${accessToken}`,
      Accept: "application/json",
      ...(body === undefined ? {} : { "Content-Type": "application/json" }),
    },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!response.ok) {
    const answer = await response.json().catch(() => null);
    throw new ChatError(response.status, typeof answer?.reason === "string" ? answer.reason : null);
  }
  return response;
}

async function read<T>(path: string, accessToken: string): Promise<T> {
  return (await call("GET", path, accessToken)).json();
}

export async function getRooms(accessToken: string): Promise<Room[]> {
  return (await read<{ items: Room[] }>(ROOMS, accessToken)).items;
}

export function getRoom(accessToken: string, brandId: string): Promise<RoomDetail> {
  return read(`${ROOMS}/${encodeURIComponent(brandId)}`, accessToken);
}

/** The newest messages, or those before a position; oldest first. */
export function getHistory(accessToken: string, brandId: string, before?: number): Promise<MessagePage> {
  return read(messagesOf(brandId) + (before === undefined ? "" : `?before=${before}`), accessToken);
}

export function getChanges(accessToken: string, brandId: string, since: number): Promise<MessagePage> {
  return read(`${messagesOf(brandId)}?since=${since}`, accessToken);
}

/** Sending again with the same id is safe: it stays one message. */
export async function sendMessage(accessToken: string, brandId: string, clientMessageId: string, text: string): Promise<ChatMessage> {
  return (await call("POST", messagesOf(brandId), accessToken, { clientMessageId, text })).json();
}

export async function deleteMessage(accessToken: string, brandId: string, messageId: string): Promise<void> {
  await call("DELETE", messageOf(brandId, messageId), accessToken);
}

export async function acceptRules(accessToken: string): Promise<void> {
  await call("POST", "/api/v1/community/me/rules", accessToken, { version: RULES_VERSION });
}

export type ReportReason = "SPAM" | "INSULT" | "HATE" | "THREAT" | "CHILD_SAFETY" | "NICKNAME" | "OTHER";

const messageOf = (brandId: string, messageId: string) => `${messagesOf(brandId)}/${encodeURIComponent(messageId)}`;

export async function reportMessage(accessToken: string, brandId: string, messageId: string, reason: ReportReason): Promise<void> {
  await call("POST", `${messageOf(brandId, messageId)}/report`, accessToken, { reason });
}

/** Hides everything its author writes, in every room, for this collector only. */
export async function blockAuthor(accessToken: string, brandId: string, messageId: string): Promise<void> {
  await call("POST", `${messageOf(brandId, messageId)}/block-author`, accessToken);
}

export interface Block {
  blockId: string;
  /** Null when the account is closed. */
  nickname: string | null;
}

const BLOCKS = "/api/v1/community/me/blocks";

export async function getBlocks(accessToken: string): Promise<Block[]> {
  return (await read<{ items: Block[] }>(BLOCKS, accessToken)).items;
}

export async function unblock(accessToken: string, blockId: string): Promise<void> {
  await call("DELETE", `${BLOCKS}/${encodeURIComponent(blockId)}`, accessToken);
}

/** The list with newer versions of messages put in and deleted ones taken out, oldest first. */
export function merge(shown: ChatMessage[], incoming: ChatMessage[]): ChatMessage[] {
  if (incoming.length === 0) return shown;
  const byId = new Map(shown.map((message) => [message.messageId, message]));
  for (const message of incoming) {
    if (message.deleted) byId.delete(message.messageId);
    else byId.set(message.messageId, message);
  }
  return [...byId.values()].sort((a, b) => a.position - b.position);
}
