import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { ConfirmationService } from 'primeng/api';
import { of } from 'rxjs';
import { CurrentUserService } from '../../core/current-user.service';
import { Pack } from '../../core/models';
import { slotAvailability } from './pack-availability';
import { PackDetailsDialog } from './pack-details-dialog';
import { PackFormDialog } from './pack-form-dialog';
import { toMajor, toMinor } from './pack-money';
import { PackStore } from './pack-store';
import { Packs } from './packs';

const ADMIN = ['PACK:READ', 'PACK:CREATE', 'PACK:UPDATE', 'PACK:DELETE', 'PACK:SUBMIT_FOR_REVIEW',
  'PACK:WITHDRAW_FROM_REVIEW', 'PACK:APPROVE', 'PACK:PUBLISH', 'PACK:RETIRE'];

const pack = (status: string, extra: Partial<Pack> = {}): Pack => ({
  packDefinitionId: 'p1',
  brandId: 'brand-1',
  name: 'Starter',
  priceMinor: 499,
  currency: 'USD',
  saleStartsAt: null,
  saleEndsAt: null,
  status,
  packSize: 1,
  slots: [{ rarity: 'Common', itemCount: 1, templateIds: ['t1'] }],
  createdByUserId: 'author',
  updatedByUserId: 'author',
  reviewComment: null,
  version: 3,
  updatedAt: '2026-12-01T00:00:00Z',
  ...extra,
});

function providers(me: { userId: string; permissions: string[]; mfaRequired?: boolean }) {
  return [
    provideRouter([]),
    provideHttpClient(),
    provideHttpClientTesting(),
    { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => 'brand-1' } } } },
    {
      provide: CurrentUserService,
      useValue: {
        me: () => ({ userId: me.userId, permissions: me.permissions, catalogMfaRequired: me.mfaRequired ?? false }),
        hasRecentStepUp: () => false,
        ensureLoaded: () => of(null),
      },
    },
  ];
}

describe('Pack money', () => {
  it('converts between typed amounts and minor units without rounding', () => {
    expect(toMinor('4.99', 'USD')).toBe(499);
    expect(toMinor('19', 'USD')).toBe(1900);
    expect(toMinor('0.1', 'USD')).toBe(10);
    expect(toMinor('4.999', 'USD')).toBeNull();
    expect(toMinor('-1', 'USD')).toBeNull();
    expect(toMinor('1,50', 'USD')).toBeNull();
    expect(toMajor(499, 'USD')).toBe('4.99');
    expect(toMajor(5, 'USD')).toBe('0.05');
    expect(toMinor('500', 'JPY')).toBe(500);
    expect(toMajor(500, 'JPY')).toBe('500');
  });
});

describe('Pack availability preview', () => {
  it('counts only published templates against the cards of a slot', () => {
    const slot = { rarity: null, itemCount: 2, templateIds: ['a', 'b', 'c'] };

    expect(slotAvailability(slot, new Set(['a', 'b', 'c'])).fillable).toBe(true);
    expect(slotAvailability(slot, new Set(['a'])))
      .toEqual({ cards: 2, publishedTemplates: 1, poolSize: 3, fillable: false });
    // enough published, but the API refuses a pool that still holds an unpublished one
    expect(slotAvailability(slot, new Set(['a', 'b'])).fillable).toBe(false);
  });
});

describe('Pack store', () => {
  function setup(userId: string, mfaRequired = false) {
    TestBed.configureTestingModule({ providers: [PackStore, ...providers({ userId, permissions: ADMIN, mfaRequired })] });
    const store = TestBed.inject(PackStore);
    store.brandId = 'brand-1';
    store.brand.set({ licenseStatus: 'ACTIVE' } as never);
    return { store, http: TestBed.inject(HttpTestingController) };
  }

  it('never offers review to the author, and offers it to another brand admin', () => {
    const author = setup('author').store;
    expect(author.canReview(pack('READY_FOR_REVIEW'))).toBe(false);
    TestBed.resetTestingModule();
    expect(setup('reviewer').store.canReview(pack('READY_FOR_REVIEW'))).toBe(true);
  });

  it('offers no review, publish or retire without MFA step-up', () => {
    const { store } = setup('reviewer', true);

    expect(store.canReview(pack('READY_FOR_REVIEW'))).toBe(false);
    expect(store.canPublish(pack('APPROVED'))).toBe(false);
    expect(store.canRetire(pack('PUBLISHED'))).toBe(false);
  });

  it('changes content only in draft or changes-requested, and only for an active brand', () => {
    const { store } = setup('author');

    expect(store.canEdit(pack('CHANGES_REQUESTED'))).toBe(true);
    expect(store.canEdit(pack('APPROVED'))).toBe(false);
    expect(store.canDelete(pack('CHANGES_REQUESTED'))).toBe(false);
    store.brand.set({ licenseStatus: 'SUSPENDED' } as never);
    expect(store.canCreate()).toBe(false);
    expect(store.canSubmit(pack('DRAFT'))).toBe(false);
  });

  it('can take an approved pack that will not publish back to draft', () => {
    const { store } = setup('reviewer');

    expect(store.canWithdraw(pack('APPROVED'))).toBe(true);
    expect(store.canWithdraw(pack('PUBLISHED'))).toBe(false);
  });

  it('reviews and publishes the version that was read', () => {
    const { store, http } = setup('reviewer');
    store.showDetail(pack('READY_FOR_REVIEW'));

    store.review(store.detail()!, 'APPROVE', null);
    const review = http.expectOne('/api/v1/brands/brand-1/packs/p1/review');
    expect(review.request.body).toEqual({ decision: 'APPROVE', comment: null, version: 3 });
    review.flush(pack('APPROVED', { version: 4 }));
    http.expectOne('/api/v1/brands/brand-1/packs').flush([]);

    store.publish(store.detail()!);
    expect(http.expectOne('/api/v1/brands/brand-1/packs/p1/publish').request.body).toEqual({ version: 4 });
  });

  it('shows the refusal and reads the pack again when a step is rejected', () => {
    const { store, http } = setup('reviewer');
    store.showDetail(pack('APPROVED'));

    store.publish(store.detail()!);
    http.expectOne('/api/v1/brands/brand-1/packs/p1/publish')
      .flush('a slot cannot be filled', { status: 409, statusText: 'Conflict' });
    http.expectOne('/api/v1/brands/brand-1/packs/p1').flush(pack('APPROVED', { version: 5 }));
    http.expectOne('/api/v1/brands/brand-1/packs').flush([]);
    http.expectOne('/api/v1/brands/brand-1/collections').flush([]);

    expect(store.errorMessage()).toBe('a slot cannot be filled');
    expect(store.detail()?.version).toBe(5);
    expect(store.saving()).toBe(false);
  });
});

describe('Pack form', () => {
  function setup() {
    TestBed.configureTestingModule({
      imports: [PackFormDialog],
      providers: [PackStore, ...providers({ userId: 'author', permissions: ADMIN })],
    });
    const store = TestBed.inject(PackStore);
    store.brandId = 'brand-1';
    store.templates.set([
      { templateId: 't1', label: 'One', collectionName: 'Base', published: true },
      { templateId: 't2', label: 'Two', collectionName: 'Base', published: true },
      { templateId: 't3', label: 'Old', collectionName: 'Base', published: false },
    ]);
    const fixture = TestBed.createComponent(PackFormDialog);
    return { store, fixture, form: fixture.componentInstance, http: TestBed.inject(HttpTestingController) };
  }

  const ids = (groups: { items: { templateId: string }[] }[]) => groups.flatMap((g) => g.items.map((t) => t.templateId));

  it('offers published templates not used elsewhere, and keeps a retired one removable', () => {
    const { store, fixture, form } = setup();
    store.form.set({
      item: pack('DRAFT', {
        slots: [
          { rarity: null, itemCount: 1, templateIds: ['t1', 't3'] },
          { rarity: null, itemCount: 1, templateIds: [] },
        ],
      }),
    });
    TestBed.tick();
    fixture.detectChanges();

    expect(ids(form.options(form.slots[0]))).toEqual(['t1', 't2', 't3']);
    expect(ids(form.options(form.slots[1]))).toEqual(['t2']);
  });

  it('sends the price in minor units and the edited version', () => {
    const { store, fixture, form, http } = setup();
    store.form.set({ item: pack('DRAFT') });
    TestBed.tick();
    fixture.detectChanges();
    form.form.price = '12.50';

    form.save();

    const request = http.expectOne('/api/v1/brands/brand-1/packs/p1');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toMatchObject({ priceMinor: 1250, version: 3 });
  });

  it('sends nothing while a slot still holds an unpublished template', () => {
    const { store, fixture, form, http } = setup();
    store.templatesLoaded.set(true);
    store.form.set({ item: pack('DRAFT', { slots: [{ rarity: null, itemCount: 1, templateIds: ['t1', 't3'] }] }) });
    TestBed.tick();
    fixture.detectChanges();

    form.save();

    expect(form.slotError(form.slots[0])).toContain('not published');
    http.expectNone('/api/v1/brands/brand-1/packs/p1');
  });

  it('sends nothing while a slot has fewer templates than cards', () => {
    const { store, fixture, form, http } = setup();
    store.form.set({ item: null });
    TestBed.tick();
    fixture.detectChanges();
    Object.assign(form.form, { name: 'Starter', price: '4.99' });

    form.save();

    http.expectNone('/api/v1/brands/brand-1/packs');
  });
});

describe('Packs page', () => {
  async function render(permissions: string[]) {
    TestBed.configureTestingModule({ imports: [Packs], providers: providers({ userId: 'u1', permissions }) });
    const fixture = TestBed.createComponent(Packs);
    const http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne('/api/v1/brands/brand-1').flush({ brandId: 'brand-1', name: 'Pokemon', licenseStatus: 'ACTIVE' });
    http.expectOne('/api/v1/brands/brand-1/packs').flush([]);
    http.expectOne('/api/v1/brands/brand-1/collections').flush([]);
    fixture.detectChanges();
    await fixture.whenStable();
    http.verify();
    return fixture.nativeElement as HTMLElement;
  }

  it('lets an editor create a pack', async () => {
    const root = await render(['PACK:READ', 'PACK:CREATE']);

    expect(root.querySelector('h1')?.textContent).toContain('Pokemon packs');
    expect(root.textContent).toContain('No packs yet.');
    expect(root.textContent).toContain('New pack');
  });

  it('gives a viewer no way to create one', async () => {
    const root = await render(['PACK:READ']);

    expect(root.textContent).not.toContain('New pack');
  });
});

describe('Pack details', () => {
  async function render(userId: string, shown: Pack) {
    TestBed.configureTestingModule({
      imports: [PackDetailsDialog],
      providers: [PackStore, ConfirmationService, ...providers({ userId, permissions: ADMIN })],
    });
    const store = TestBed.inject(PackStore);
    store.brand.set({ licenseStatus: 'ACTIVE' } as never);
    store.templates.set([{ templateId: 't1', label: 'One', collectionName: 'Base', published: false }]);
    store.templatesLoaded.set(true);
    const fixture = TestBed.createComponent(PackDetailsDialog);
    store.showDetail(shown);
    fixture.detectChanges();
    await fixture.whenStable();
    return document.body.textContent ?? '';
  }

  it('lets another brand admin review, and warns about a slot that cannot be filled', async () => {
    const text = await render('reviewer', pack('READY_FOR_REVIEW'));

    expect(text).toContain('Some slots cannot be filled');
    expect(text).toContain('not published');
    expect(text).toContain('Approve');
  });

  it('tells the author that someone else has to review it', async () => {
    const text = await render('author', pack('READY_FOR_REVIEW'));

    expect(text).toContain('Waiting for another brand admin');
    expect(text).not.toContain('Approve');
  });
});
