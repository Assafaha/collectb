import { Browser, BrowserContext, Locator, Page, expect, test } from '@playwright/test';
import { AUTHOR_EMAIL, REVIEWER_EMAIL, openCatalog, runId, signIn } from './session';

/** A 1x1 PNG, enough for the upload pipeline (checksum, presigned PUT, registration) to run end to end. */
const PNG = Buffer.from(
  'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mP8z8BQDwAEhQGAhKmMIQAAAABJRU5ErkJggg==',
  'base64',
);

const COLLECTION_CODE = `E2E-${runId}`;
const COLLECTION_NAME = `E2E collection ${runId}`;
const TEMPLATE_CODE = `E2E-T-${runId}`;
const TEMPLATE_NAME = `E2E template ${runId}`;


/** Button and menu names start with an icon glyph, so match the label at the end of the name. */
const named = (label: string) => new RegExp(`(^|\\s)${label.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}$`);

/** Clicks a row action: the row's main button if it carries the label, otherwise through the overflow menu. */
async function rowAction(page: Page, row: Locator, label: string): Promise<void> {
  // the grid renders rows and their action cells asynchronously: wait for any button before deciding where the action is
  await row.getByRole('button').first().waitFor();
  const main = row.getByRole('button', { name: named(label) });
  if (await main.count()) {
    await main.click();
    return;
  }
  await row.getByRole('button', { name: 'More actions' }).click();
  await page.getByRole('menuitem', { name: named(label) }).click();
}

const collectionsRow = (page: Page, code: string) =>
  page.locator('app-collections-panel').getByRole('row').filter({ hasText: code });
const templatesRow = (page: Page, code: string) =>
  page.locator('app-templates-panel').getByRole('row').filter({ hasText: code });

async function actionLabels(page: Page, row: Locator): Promise<string[]> {
  const labels: string[] = [];
  for (const button of await row.getByRole('button').all()) {
    const name = (await button.textContent())?.trim();
    if (name) labels.push(name);
  }
  await row.getByRole('button', { name: 'More actions' }).click();
  for (const item of await page.getByRole('menuitem').all()) {
    labels.push((await item.textContent())?.trim() ?? '');
  }
  await page.keyboard.press('Escape');
  return labels;
}

/** Approves an item in the review queue (the reviewer is never the author). */
async function approve(page: Page, code: string, kind: 'template' | 'collection'): Promise<void> {
  const queue = page.locator('app-review-queue');
  const row = queue.getByRole('row').filter({ hasText: code });
  await rowAction(page, row, 'Review…');
  const dialog = page.getByRole('dialog', { name: new RegExp(`Review ${kind}`) });
  await dialog.getByLabel('Comment').fill('Approved by the Playwright suite');
  await dialog.getByRole('button', { name: 'Approve' }).click();
  await expect(dialog).toHaveCount(0);
  await expect(row).toContainText('APPROVED');
}

/** Publishes an approved item from the review queue; it then leaves the queue. */
async function publish(page: Page, code: string): Promise<void> {
  const queue = page.locator('app-review-queue');
  await rowAction(page, queue.getByRole('row').filter({ hasText: code }), 'Publish');
  await expect(queue.getByRole('row').filter({ hasText: code })).toHaveCount(0);
}

test.describe.serial('catalog workflow: author creates, reviewer approves and publishes', () => {
  let author: BrowserContext;
  let authorPage: Page;

  test.beforeAll(async ({ browser }: { browser: Browser }) => {
    author = await browser.newContext();
    authorPage = await author.newPage();
    await signIn(authorPage, AUTHOR_EMAIL);
    await openCatalog(authorPage);
  });

  test.afterAll(async () => {
    await author.close();
  });

  test('creates a collection through the dialog and edits it', async () => {
    await authorPage.getByRole('button', { name: 'New collection' }).click();
    const dialog = authorPage.getByRole('dialog');
    await dialog.getByLabel('Code').fill(COLLECTION_CODE);
    await dialog.getByLabel('Name').fill(COLLECTION_NAME);
    await dialog.getByRole('button', { name: 'Create collection' }).click();
    await expect(dialog).toHaveCount(0);

    const row = collectionsRow(authorPage, COLLECTION_CODE);
    await expect(row).toContainText('DRAFT');

    await rowAction(authorPage, row, 'Edit');
    await authorPage.getByRole('dialog').getByLabel('Description').fill('Created by the Playwright suite');
    await authorPage.getByRole('dialog').getByRole('button', { name: 'Save changes' }).click();
    await expect(authorPage.getByRole('dialog')).toHaveCount(0);

    await rowAction(authorPage, row, 'View details');
    await expect(authorPage.getByRole('dialog')).toContainText('Created by the Playwright suite');
    await authorPage.getByRole('dialog').getByRole('button', { name: 'Close' }).first().click();
  });

  test('validates the template form, uploads media inline and creates the template', async () => {
    await collectionsRow(authorPage, COLLECTION_CODE).getByRole('gridcell').first().click();
    await authorPage.getByRole('button', { name: 'New template' }).click();
    const dialog = authorPage.getByRole('dialog');

    await dialog.getByRole('button', { name: /Create template/ }).click();
    await expect(dialog.locator('.catalog-field-error').first()).toBeVisible();

    await dialog.getByRole('button', { name: 'Upload new media…' }).click();
    const upload = authorPage.getByRole('dialog', { name: 'Upload media' });
    await upload.locator('input[type=file]').setInputFiles({ name: `e2e-${runId}.png`, mimeType: 'image/png', buffer: PNG });
    await upload.getByRole('button', { name: 'Upload', exact: true }).click();
    await expect(upload).toHaveCount(0, { timeout: 30_000 });
    // the freshly uploaded file is selected in the picker
    await expect(dialog.getByRole('button', { name: new RegExp(`e2e-${runId}\\.png`) })).toHaveAttribute('aria-pressed', 'true');

    await dialog.getByLabel('Code').fill(TEMPLATE_CODE);
    await dialog.getByLabel('Display name').fill(TEMPLATE_NAME);
    await dialog.getByLabel('Edition size').fill('25');
    await dialog.getByLabel('Metadata URI').fill(`https://example.com/e2e/${runId}.json`);
    await dialog.getByRole('button', { name: 'Add trait' }).click();
    await dialog.getByLabel("Trait 1 name").fill('Type');
    await dialog.getByLabel("Trait 1 value").fill('Fire');
    await dialog.getByRole('button', { name: /Create template/ }).click();
    await expect(dialog).toHaveCount(0);

    await expect(templatesRow(authorPage, TEMPLATE_CODE)).toContainText('DRAFT');
  });

  test('the author submits both for review and is never offered the review', async () => {
    const template = templatesRow(authorPage, TEMPLATE_CODE);
    await rowAction(authorPage, template, 'Submit for review');
    await expect(template).toContainText('READY');
    expect(await actionLabels(authorPage, template)).not.toContain('Review…');

    const collection = collectionsRow(authorPage, COLLECTION_CODE);
    await rowAction(authorPage, collection, 'Submit for review');
    await expect(collection).toContainText('READY');
    expect(await actionLabels(authorPage, collection)).not.toContain('Review…');
  });

  // Catalog rules: a template is reviewed and published only once its collection is approved, and a collection
  // is published only once it has a published template.
  test('the reviewer approves the collection, publishes the template, then publishes the collection', async ({ browser }) => {
    const context = await browser.newContext();
    const page = await context.newPage();
    try {
      await signIn(page, REVIEWER_EMAIL);
      await openCatalog(page);
      await page.getByRole('tab', { name: /Review queue/ }).click();
      await approve(page, COLLECTION_CODE, 'collection');
      await approve(page, TEMPLATE_CODE, 'template');
      await publish(page, TEMPLATE_CODE);
      await publish(page, COLLECTION_CODE);

      await page.getByRole('tab', { name: /Collections & templates/ }).click();
      await expect(collectionsRow(page, COLLECTION_CODE)).toContainText('PUBLISHED');
    } finally {
      await context.close();
    }
  });

  test('a draft collection is deleted only after confirming', async () => {
    const code = `E2E-D-${runId}`;
    await authorPage.reload();
    await authorPage.getByRole('button', { name: 'New collection' }).click();
    const dialog = authorPage.getByRole('dialog');
    await dialog.getByLabel('Code').fill(code);
    await dialog.getByLabel('Name').fill(`E2E delete me ${runId}`);
    await dialog.getByRole('button', { name: 'Create collection' }).click();
    const row = collectionsRow(authorPage, code);
    await expect(row).toBeVisible();

    await rowAction(authorPage, row, 'Delete');
    await authorPage.getByRole('alertdialog').or(authorPage.getByRole('dialog')).getByRole('button', { name: 'Cancel' }).click().catch(() => undefined);
    await expect(row).toBeVisible();

    await rowAction(authorPage, row, 'Delete');
    await authorPage.getByRole('button', { name: 'Delete', exact: true }).last().click();
    await expect(collectionsRow(authorPage, code)).toHaveCount(0);
  });
});
