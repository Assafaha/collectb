import { ApiError, apiGet } from "./api";

/** Mirrors com.example.collectb.purchase.web.OrderResponse. */
export interface Order {
  orderId: string;
  packDefinitionId: string;
  name: string;
  brandId: string;
  priceMinor: number;
  currency: string;
  status:
    | "HELD"
    | "PAYMENT_PENDING"
    | "PAID"
    | "FULFILLED"
    | "EXPIRED"
    | "FAILED"
    | "CANCELLED"
    | "REFUND_PENDING"
    | "REFUNDED";
  expiresAt: string;
  packId: string | null;
}

export interface SealedPack {
  packId: string;
  name: string;
  cardCount: number;
  openable: boolean;
  acquiredAt: string;
  transferConfirming: boolean;
}

export interface OpenedPack {
  packId: string;
  name: string;
  cardCount: number;
  openedAt: string;
}

export interface OpenedCard {
  position: number;
  adcId: string;
  templateId: string;
  templateName: string | null;
  rarity: string | null;
  editionSize: number | null;
  serial: number;
}

/** A POST with the user's token. The API's error bodies here are fixed sentences meant for the collector. */
export async function apiPost<T>(path: string, accessToken: string, body?: unknown, key?: string): Promise<T> {
  const headers: Record<string, string> = { Authorization: `Bearer ${accessToken}`, Accept: "application/json" };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  if (key) headers["Idempotency-Key"] = key;
  const response = await fetch(path, {
    method: "POST",
    headers,
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!response.ok) {
    const expected = [400, 403, 409, 422, 429, 503].includes(response.status);
    const reason = expected ? await response.text() : "";
    // a JSON body is the framework's, not a sentence for the collector
    throw new ApiError(response.status, reason && !reason.startsWith("{") ? reason : "Something went wrong. Try again.");
  }
  return (response.status === 204 ? undefined : await response.json()) as T;
}

const ORDERS = "/api/v1/collectors/me/orders";
const PACKS = "/api/v1/collectors/me/packs";

/** Reserves one pack. Repeating the same key returns the same order. */
export function checkout(accessToken: string, packDefinitionId: string, key: string): Promise<Order> {
  return apiPost<Order>(ORDERS, accessToken, { packDefinitionId }, key);
}

export function getOrder(accessToken: string, orderId: string): Promise<Order> {
  return apiGet<Order>(`${ORDERS}/${encodeURIComponent(orderId)}`, accessToken);
}

export function payOrder(accessToken: string, orderId: string): Promise<Order> {
  return apiPost<Order>(`${ORDERS}/${encodeURIComponent(orderId)}/pay`, accessToken);
}

export function cancelOrder(accessToken: string, orderId: string): Promise<Order> {
  return apiPost<Order>(`${ORDERS}/${encodeURIComponent(orderId)}/cancel`, accessToken);
}

export async function getSealedPacks(accessToken: string): Promise<SealedPack[]> {
  return (await apiGet<{ items: SealedPack[] }>(`${PACKS}?size=100`, accessToken)).items;
}

export async function getOpenedPacks(accessToken: string): Promise<OpenedPack[]> {
  return (await apiGet<{ items: OpenedPack[] }>(`${PACKS}/opened?size=100`, accessToken)).items;
}

/** Opens a sealed pack; for an opened one it returns the same cards again. */
export async function openPack(accessToken: string, packId: string): Promise<OpenedCard[]> {
  return (await apiPost<{ cards: OpenedCard[] }>(`${PACKS}/${encodeURIComponent(packId)}/open`, accessToken)).cards;
}
