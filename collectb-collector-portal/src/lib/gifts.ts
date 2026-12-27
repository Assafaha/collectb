import { apiGet } from "./api";
import { apiPost } from "./shop";

/** Mirrors com.example.collectb.cardtransfer.web.CardGiftController.GiftResponse. It never says who the other collector is. */
export interface Gift {
  giftId: string;
  direction: "INCOMING" | "OUTGOING";
  status: "OFFERED" | "ACCEPTED" | "DECLINED" | "CANCELLED" | "EXPIRED";
  templateId: string;
  templateName: string | null;
  rarity: string | null;
  editionSize: number | null;
  serial: number;
  createdAt: string;
  expiresAt: string;
  endedAt: string | null;
}

const ME = "/api/v1/collectors/me";

export async function getGifts(accessToken: string): Promise<Gift[]> {
  return (await apiGet<{ items: Gift[] }>(`${ME}/gifts`, accessToken)).items;
}

/** Offers a card to the collector whose code this is. Repeating the same key returns the same offer. */
export function sendCard(accessToken: string, adcId: string, recipientCode: string, key: string): Promise<Gift> {
  return apiPost<Gift>(`${ME}/adcs/${encodeURIComponent(adcId)}/gift`, accessToken, { recipientCode }, key);
}

export function answerGift(accessToken: string, giftId: string, answer: "accept" | "decline" | "cancel"): Promise<Gift> {
  return apiPost<Gift>(`${ME}/gifts/${encodeURIComponent(giftId)}/${answer}`, accessToken);
}

/** The collector's own code, which they give to someone who wants to send them a card. */
export async function getMyCode(accessToken: string): Promise<string> {
  return (await apiGet<{ code: string }>(`${ME}/code`, accessToken)).code;
}

export async function renewMyCode(accessToken: string): Promise<string> {
  return (await apiPost<{ code: string }>(`${ME}/code/renew`, accessToken)).code;
}

/** Offers waiting for this collector's answer. */
export function waitingForMe(gifts: Gift[]): number {
  return gifts.filter((gift) => gift.direction === "INCOMING" && gift.status === "OFFERED").length;
}

/** Tells the menu that its count of offers is out of date. */
export const OFFERS_CHANGED = "collectb:offers-changed";
