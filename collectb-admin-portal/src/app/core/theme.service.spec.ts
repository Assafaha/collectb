import { vi } from 'vitest';
import { TestBed } from '@angular/core/testing';
import { THEME_KEY, ThemeService } from './theme.service';

describe('ThemeService', () => {
  let listener: () => void;
  const system = { matches: false, addEventListener: (_: string, changed: () => void) => (listener = changed) };
  const original = window.matchMedia;

  const store = new Map<string, string>();

  beforeEach(() => {
    store.clear();
    vi.stubGlobal('localStorage', {
      getItem: (key: string) => store.get(key) ?? null,
      setItem: (key: string, value: string) => store.set(key, value),
    });
    system.matches = false;
    window.matchMedia = (() => system) as unknown as typeof window.matchMedia;
  });

  afterEach(() => {
    window.matchMedia = original;
    vi.unstubAllGlobals();
    document.documentElement.classList.remove('p-dark');
  });

  const dark = () => document.documentElement.classList.contains('p-dark');

  it('follows the operating system until the user picks', () => {
    const theme = TestBed.inject(ThemeService);
    expect(theme.appearance()).toBe('light');
    expect(dark()).toBe(false);

    system.matches = true;
    listener();

    expect(theme.appearance()).toBe('dark');
    expect(dark()).toBe(true);
  });

  it('keeps the pick over the operating system', () => {
    const theme = TestBed.inject(ThemeService);

    theme.toggle();
    system.matches = false;
    listener();

    expect(theme.appearance()).toBe('dark');
    expect(localStorage.getItem(THEME_KEY)).toBe('dark');
  });

  it('starts from the stored pick', () => {
    localStorage.setItem(THEME_KEY, 'dark');

    expect(TestBed.inject(ThemeService).appearance()).toBe('dark');
    expect(dark()).toBe(true);
  });
});
