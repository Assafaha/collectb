import { Page, expect } from '@playwright/test';

/** The seeded Pokemon brand (see docs/dev-seed-data.md). */
export const POKEMON_BRAND_ID = '11111111-1111-1111-1111-111111111111';
export const AUTHOR_EMAIL = 'breviewer2@example.com';
export const REVIEWER_EMAIL = 'breviewer1@example.com';

/** The shared development-only password of the seed users, supplied by the environment (never committed). */
export function password(): string {
  const value = process.env['E2E_PASSWORD'];
  if (!value) {
    throw new Error('Set E2E_PASSWORD (the dev seed password from docs/dev-seed-data.md), e.g. in e2e/.env.local');
  }
  return value;
}

/** A short unique suffix so repeated runs never collide on codes. */
export const runId = Date.now().toString(36).toUpperCase();

/** Signs in through the real authorization-code + PKCE flow (portal -> hosted login form -> portal). */
export async function signIn(page: Page, email: string): Promise<void> {
  await page.goto('/');
  await page.locator('#username').waitFor();
  await page.locator('#username').fill(email);
  await page.locator('#password').fill(password());
  await page.getByRole('button', { name: 'Sign in' }).click();
  await expect(page).toHaveURL(/127\.0\.0\.1:3000|localhost:3000/);
  await expect(page.locator('#username')).toHaveCount(0);
  // the callback exchanges the code for tokens; navigating away before it finishes drops the session
  await expect(page.getByRole('heading', { level: 1, name: 'My Brands' })).toBeVisible();
}

export async function openCatalog(page: Page): Promise<void> {
  await page.goto(`/brands/${POKEMON_BRAND_ID}/catalog`);
  await expect(page.getByRole('tab', { name: /Collections & templates/ })).toBeVisible();
}
