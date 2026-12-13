import { DOCUMENT, Injectable, inject, signal } from '@angular/core';

export type Appearance = 'light' | 'dark';

/** Shared with the script in index.html that sets the appearance before the app loads. */
export const THEME_KEY = 'cb-theme';

/** Light or dark. It follows the operating system until the user picks one, then keeps the pick. */
@Injectable({ providedIn: 'root' })
export class ThemeService {
  private readonly document = inject(DOCUMENT);
  private readonly system = this.document.defaultView?.matchMedia?.('(prefers-color-scheme: dark)');

  readonly appearance = signal<Appearance>(this.stored() ?? this.systemAppearance());

  constructor() {
    this.apply(this.appearance());
    this.system?.addEventListener('change', () => {
      if (!this.stored()) {
        this.apply(this.systemAppearance());
      }
    });
  }

  toggle(): void {
    const next = this.appearance() === 'dark' ? 'light' : 'dark';
    try {
      localStorage.setItem(THEME_KEY, next);
    } catch {
      // Storage can be blocked; the choice then lasts until the page is reloaded.
    }
    this.apply(next);
  }

  private apply(appearance: Appearance): void {
    this.appearance.set(appearance);
    this.document.documentElement.classList.toggle('p-dark', appearance === 'dark');
  }

  private stored(): Appearance | null {
    try {
      const value = localStorage.getItem(THEME_KEY);
      return value === 'light' || value === 'dark' ? value : null;
    } catch {
      return null;
    }
  }

  /** Dark when the system says nothing: the portal's original look. */
  private systemAppearance(): Appearance {
    return this.system && !this.system.matches ? 'light' : 'dark';
  }
}
