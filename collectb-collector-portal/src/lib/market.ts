import { ApiError, apiGet } from "./api";
import { apiPost } from "./shop";

/** Mirrors com.example.collectb.market.web. Nothing here ever says who the other collector is. */
export interface CardFacts {
  templateId: string;
  name: string | null;
  rarity: string | null;
  editionSize: number | null;
}

export interface Bid {
  bidId: string;
  card: CardFacts;
  priceMinor: number;
  currency: string;
  status: "OPEN" | "CONFIRMED" | "COMPLETED" | "WITHDRAWN" | "EXPIRED";
  tradeId: string | null;
  createdAt: string;
  expiresAt: string;
  endedAt: string | null;
  answers: { answerId: string; serial: number; priceMinor: number; status: "OFFERED" | "CHOSEN" }[];
}

export interface IncomingBid {
  bidId: string;
  card: CardFacts;
  priceMinor: number;
  currency: string;
  expiresAt: string;
  cards: { adcId: string; serial: number }[];
}

export interface OwnAnswer {
  answerId: string;
  bidId: string;
  card: CardFacts;
  serial: number;
  priceMinor: number;
  chargeMinor: number;
  proceedsMinor: number;
  currency: string;
  status: "OFFERED" | "CHOSEN" | "SOLD" | "WITHDRAWN" | "CLOSED";
  /** False while the card cannot be sold, for example because it is on offer as a gift. */
  available: boolean;
  createdAt: string;
  endedAt: string | null;
}

/** What the payment provider takes from a card payment. */
export interface ChargeRate {
  chargeBps: number;
  chargeFixedMinor: number;
}

export interface Proceeds {
  availableMinor: number;
  heldMinor: number;
  currency: string;
  payouts: { payoutId: string; amountMinor: number; currency: string; createdAt: string }[];
}

export interface Trade {
  tradeId: string;
  bidId: string;
  card: CardFacts;
  serial: number;
  priceMinor: number;
  currency: string;
  status:
    | "RESERVED"
    | "PAYMENT_PENDING"
    | "PAID"
    | "COMPLETED"
    | "EXPIRED"
    | "FAILED"
    | "CANCELLED"
    | "REFUND_PENDING"
    | "REFUNDED";
  expiresAt: string;
}

export interface Market {
  bids: Bid[];
  inbox: { bids: IncomingBid[]; answers: OwnAnswer[] } & ChargeRate;
}

const ME = "/api/v1/collectors/me";
export const BID_DAYS = [7, 14, 30];

/** Whether a visitor who is not signed in may be invited to bid. */
export async function isBiddingOpen(): Promise<boolean> {
  return (await fetch("/api/v1/catalog/bidding")).ok;
}

/** Undefined where bidding is switched off: the API has no such address there. */
async function orOff<T>(read: Promise<T>): Promise<T | undefined> {
  try {
    return await read;
  } catch (failure) {
    if (failure instanceof ApiError && failure.status === 404) return undefined;
    throw failure;
  }
}

export async function getMyBids(accessToken: string): Promise<Bid[] | undefined> {
  return (await orOff(apiGet<{ items: Bid[] }>(`${ME}/bids`, accessToken)))?.items;
}

/** The collector's own bids and what others bid for their cards; undefined where bidding is switched off. */
export async function getMarket(accessToken: string): Promise<Market | undefined> {
  const [bids, inbox] = await Promise.all([
    getMyBids(accessToken),
    orOff(apiGet<Market["inbox"]>(`${ME}/bid-inbox`, accessToken)),
  ]);
  return bids && inbox && { bids, inbox };
}

/** Repeating the same key returns the same bid. */
export function placeBid(accessToken: string, templateId: string, priceMinor: number, openDays: number, key: string) {
  return apiPost<Bid>(`${ME}/bids`, accessToken, { templateId, priceMinor, openDays }, key);
}

export function withdrawBid(accessToken: string, bidId: string): Promise<Bid> {
  return apiPost<Bid>(`${ME}/bids/${encodeURIComponent(bidId)}/withdraw`, accessToken);
}

/** Offers one card for one price. The amount shown to the seller goes along, so that another one is refused. */
export function answerBid(accessToken: string, bidId: string, adcId: string, priceMinor: number, proceedsMinor: number) {
  const body = { adcId, priceMinor, proceedsMinor };
  return apiPost<OwnAnswer>(`${ME}/bid-inbox/${encodeURIComponent(bidId)}/answers`, accessToken, body);
}

export function withdrawAnswer(accessToken: string, answerId: string): Promise<OwnAnswer> {
  return apiPost<OwnAnswer>(`${ME}/bid-inbox/answers/${encodeURIComponent(answerId)}/withdraw`, accessToken);
}

/** Hides a bid from this collector. */
export function dismissBid(accessToken: string, bidId: string): Promise<unknown> {
  return apiPost(`${ME}/bid-inbox/${encodeURIComponent(bidId)}/dismiss`, accessToken);
}

/** Reserves the card of this answer for the buyer. */
export function chooseAnswer(accessToken: string, bidId: string, answerId: string): Promise<Trade> {
  const path = `${ME}/bids/${encodeURIComponent(bidId)}/answers/${encodeURIComponent(answerId)}/confirm`;
  return apiPost<Trade>(path, accessToken);
}

const trade = (tradeId: string) => `${ME}/trades/${encodeURIComponent(tradeId)}`;

export function getTrade(accessToken: string, tradeId: string): Promise<Trade> {
  return apiGet<Trade>(trade(tradeId), accessToken);
}

export function payTrade(accessToken: string, tradeId: string): Promise<Trade> {
  return apiPost<Trade>(`${trade(tradeId)}/pay`, accessToken);
}

export function cancelTrade(accessToken: string, tradeId: string): Promise<Trade> {
  return apiPost<Trade>(`${trade(tradeId)}/cancel`, accessToken);
}

export async function getProceeds(accessToken: string): Promise<Proceeds | undefined> {
  return orOff(apiGet<Proceeds>(`${ME}/proceeds`, accessToken));
}

export function withdrawProceeds(accessToken: string, key: string): Promise<Proceeds> {
  return apiPost<Proceeds>(`${ME}/proceeds/withdraw`, accessToken, undefined, key);
}

/** As the server rounds it: half a cent goes up. */
export function chargeOn(priceMinor: number, rate: ChargeRate): number {
  return Math.floor((priceMinor * rate.chargeBps + 5000) / 10000) + rate.chargeFixedMinor;
}

/** Dollars as typed to cents; undefined for anything that is not a price between $1 and $10,000. */
export function parsePrice(typed: string): number | undefined {
  const match = /^\$?(\d{1,5})(?:\.(\d{1,2}))?$/.exec(typed.trim().replace(/,(?=\d{3})/g, ""));
  if (!match) return undefined;
  const minor = Number(match[1]) * 100 + Number((match[2] ?? "").padEnd(2, "0"));
  return minor >= 100 && minor <= 1_000_000 ? minor : undefined;
}

export const cardHref = (collectionId: string, templateId: string) => `/collections/${collectionId}/${templateId}`;
export const cardName = (card: CardFacts) => card.name ?? "Unnamed item";

/** What waits for this collector: bids to answer, answers to choose from, and a chosen card to pay for. */
export function marketWaiting(market: Market | undefined): number {
  if (!market) return 0;
  return (
    market.inbox.bids.length +
    market.bids.filter((bid) => bid.status === "CONFIRMED" || (bid.status === "OPEN" && bid.answers.length > 0)).length
  );
}
