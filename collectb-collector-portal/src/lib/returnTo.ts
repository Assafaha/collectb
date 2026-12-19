import { packsHref, pageNumber } from "./packs";

/**
 * Where a buyer was when sign-in or missing details took them away from the shop. Only the page of the packs list is
 * kept, never an address, so what is stored cannot send anyone anywhere else. It lasts as long as the tab, and no
 * longer than it takes to create an account.
 */
const KEY = "collectb.returnToPacks";
const KEPT_MS = 30 * 60_000;

export function rememberPacksPage(page: number): void {
  sessionStorage.setItem(KEY, `${page}:${Date.now()}`);
}

/** The pack list page to go back to, if a buyer was taken away from one lately. */
export function packsReturn(): string | null {
  const [page, at] = sessionStorage.getItem(KEY)?.split(":") ?? [];
  return page && Date.now() - Number(at) < KEPT_MS ? packsHref(pageNumber(page)) : null;
}

/** As above, but only once: for the step that goes there by itself. */
export function takePacksReturn(): string | null {
  const href = packsReturn();
  sessionStorage.removeItem(KEY);
  return href;
}
