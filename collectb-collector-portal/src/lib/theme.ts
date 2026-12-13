/** Light or dark. It follows the operating system until the user picks one, then keeps the pick. */
export type Appearance = "light" | "dark";

export const THEME_KEY = "cb-theme";

const CHANGED = "cb-theme-changed";

/** Runs in <head> before the first paint, so a stored pick never flashes the other appearance. */
export const THEME_SCRIPT = `(function(){try{var t=localStorage.getItem("${THEME_KEY}");if(t==="light"||t==="dark")document.documentElement.setAttribute("data-theme",t)}catch(e){}})()`;

function systemQuery(): MediaQueryList | undefined {
  return window.matchMedia?.("(prefers-color-scheme: dark)");
}

export function currentAppearance(): Appearance {
  const picked = document.documentElement.getAttribute("data-theme");
  if (picked === "light" || picked === "dark") {
    return picked;
  }
  return systemQuery()?.matches ? "dark" : "light";
}

export function setAppearance(appearance: Appearance): void {
  document.documentElement.setAttribute("data-theme", appearance);
  try {
    localStorage.setItem(THEME_KEY, appearance);
  } catch {
    // Storage can be blocked; the choice then lasts until the page is reloaded.
  }
  window.dispatchEvent(new Event(CHANGED));
}

export function watchAppearance(changed: () => void): () => void {
  const system = systemQuery();
  system?.addEventListener("change", changed);
  window.addEventListener(CHANGED, changed);
  return () => {
    system?.removeEventListener("change", changed);
    window.removeEventListener(CHANGED, changed);
  };
}
