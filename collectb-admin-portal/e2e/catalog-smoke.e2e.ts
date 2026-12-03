import { Page, expect, test } from '@playwright/test';
import { AUTHOR_EMAIL, openCatalog, signIn } from './session';

/** Other tests leave collections behind, so find the seeded one through the search box rather than by position. */
async function selectSeededCollection(page: Page): Promise<void> {
  await page.getByRole('searchbox', { name: 'Search collections' }).fill('CELEBRATIONS-25');
  await page.getByRole('gridcell', { name: 'CELEBRATIONS-25' }).click();
}

test.describe('catalog (seeded sample data)', () => {
  test.beforeEach(async ({ page }) => {
    await signIn(page, AUTHOR_EMAIL);
    await openCatalog(page);
  });

  test('shows the tabs and the seeded collection and template', async ({ page }) => {
    await expect(page.getByRole('tab', { name: /Collections & templates/ })).toBeVisible();
    await expect(page.getByRole('tab', { name: /Media/ })).toBeVisible();
    await selectSeededCollection(page);
    await expect(page.getByRole('gridcell', { name: 'CHARIZARD-004' })).toBeVisible();
  });

  test('loads the thumbnail and opens the large view on click', async ({ page }) => {
    await page.getByRole('tab', { name: /Media/ }).click();
    const thumb = page.locator('app-media-thumb img').first();
    await expect(thumb).toBeVisible();
    await expect.poll(() => thumb.evaluate((img: HTMLImageElement) => img.complete && img.naturalWidth)).toBeGreaterThan(0);
    await thumb.click();
    const large = page.locator('.preview-body img');
    await expect(large).toBeVisible();
    await expect.poll(() => large.evaluate((img: HTMLImageElement) => img.naturalWidth)).toBeGreaterThan(0);
    await page.keyboard.press('Escape');
    await expect(large).toHaveCount(0);
  });

  test('shows every template field, including the metadata URI, in the details dialog', async ({ page }) => {
    await selectSeededCollection(page);
    await page.getByRole('gridcell', { name: 'CHARIZARD-004' }).click();
    const dialog = page.getByRole('dialog');
    await expect(dialog).toContainText('Metadata URI');
    await expect(dialog).toContainText('https://example.com/dev-seed/');
    await expect(dialog).toContainText('Holo Rare');
  });
});
