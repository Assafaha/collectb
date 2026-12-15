import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { ConfirmationService } from 'primeng/api';
import { of } from 'rxjs';
import { CurrentUserService } from '../../core/current-user.service';
import { Pack } from '../../core/models';
import { shortages } from './pack-availability';
import { PackDetailsDialog } from './pack-details-dialog';
import { PackFormDialog } from './pack-form-dialog';
import { toMajor, toMinor } from './pack-money';
import { PackStore } from './pack-store';
import { Packs } from './packs';

const ADMIN = ['PACK:READ', 'PACK:CREATE', 'PACK:UPDATE', 'PACK:DELETE', 'PACK:SUBMIT_FOR_REVIEW',
  'PACK:WITHDRAW_FROM_REVIEW', 'PACK:APPROVE', 'PACK:PUBLISH', 'PACK:RETIRE'];

function option(rarityId: string, rarityName: string, weightBp: number, templateCount: number) {
  return { rarityId, rarityName, weightBp, templateCount };
}

function slot(itemCount: number, ...options: ReturnType<typeof option>[]) {
  return { itemCount, options };
}

const pack = (status: string, extra: Partial<Pack> = {}): Pack => ({
  packDefinitionId: 'p1',
  brandId: 'brand-1',
  name: 'Starter',
  priceMinor: 499,
  currency: 'USD',
  saleStartsAt: null,
  saleEndsAt: null,
  status,
  collectionId: 'c1',
  cardCount: 1,
  maxPerCollector: null,
  slots: [slot(1, option('r1', 'Common', 10_000, 2))],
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

describe('Pack shortages', () => {
  it('adds up the cards of every slot that can come out as a rarity', () => {
    const common = option('r1', 'Common', 5_000, 3);
    const rare = option('r2', 'Rare', 5_000, 1);

    expect(shortages([slot(2, common), slot(1, common)])).toEqual([]);
    expect(shortages([slot(3, common), slot(1, common, rare), slot(1, rare)])).toEqual([
      { rarityName: 'Common', needed: 4, available: 3 },
      { rarityName: 'Rare', needed: 2, available: 1 },
    ]);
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
    http.expectOne('/api/v1/brands/brand-1/rarities').flush([]);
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
    store.sets.set([{ collectionId: 'c1', name: 'Base', published: true, counts: { r1: 4, r2: 2 } }]);
    store.rarities.set([
      { rarityId: 'r1', name: 'Common', sortOrder: 1 },
      { rarityId: 'r2', name: 'Rare', sortOrder: 2 },
    ]);
    const fixture = TestBed.createComponent(PackFormDialog);
    const open = (item: Pack | null) => {
      store.form.set({ item });
      TestBed.tick();
      fixture.detectChanges();
    };
    return { store, open, form: fixture.componentInstance, http: TestBed.inject(HttpTestingController) };
  }

  it('sends the set, the card count and the odds in basis points', () => {
    const { open, form, http } = setup();
    open(null);
    Object.assign(form.form, { name: 'Booster', price: '4.99', collectionId: 'c1', cardCount: 3 });
    form.slots = [
      { itemCount: 2, options: [{ rarityId: 'r1', percent: 100 }] },
      { itemCount: 1, options: [{ rarityId: 'r1', percent: 66.67 }, { rarityId: 'r2', percent: 33.33 }] },
    ];

    form.save();

    expect(form.available('r2')).toBe(2);
    expect(http.expectOne('/api/v1/brands/brand-1/packs').request.body).toMatchObject({
      priceMinor: 499,
      collectionId: 'c1',
      cardCount: 3,
      slots: [
        { itemCount: 2, options: [{ rarityId: 'r1', weightBp: 10_000 }] },
        { itemCount: 1, options: [{ rarityId: 'r1', weightBp: 6667 }, { rarityId: 'r2', weightBp: 3333 }] },
      ],
    });
  });

  it('opens a stored pack in percent and sends the version it edited', () => {
    const { open, form, http } = setup();
    open(pack('DRAFT', { slots: [slot(1, option('r1', 'Common', 7_550, 4), option('r2', 'Rare', 2_450, 2))] }));
    expect(form.slots[0].options.map((o) => o.percent)).toEqual([75.5, 24.5]);
    form.form.price = '12.50';

    form.save();

    const request = http.expectOne('/api/v1/brands/brand-1/packs/p1');
    expect(request.request.method).toBe('PUT');
    expect(request.request.body).toMatchObject({ priceMinor: 1250, version: 3 });
  });

  it('sends nothing while the odds, the card count or the set are wrong', () => {
    const { open, form, http } = setup();
    open(null);
    Object.assign(form.form, { name: 'Booster', price: '4.99', collectionId: 'c1', cardCount: 1 });
    const line = form.slots[0].options[0];
    line.rarityId = 'r1';

    for (const percent of [99.99, 0, 100.001, null]) {
      line.percent = percent;
      form.save();
    }
    line.percent = 100;
    form.form.cardCount = 2;
    form.save();
    form.form.cardCount = 1;
    form.form.collectionId = '';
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
    http.expectOne('/api/v1/brands/brand-1/rarities').flush([]);
    http.expectOne('/api/v1/brands/brand-1/collections').flush([]);
    fixture.detectChanges();
    await fixture.whenStable();
    http.verify();
    return fixture.nativeElement as HTMLElement;
  }

  it('lets an editor create a pack', async () => {
    const root = await render(['PACK:READ', 'PACK:CREATE']);

    expect(root.textContent).toContain('Sealed packs collectors can buy');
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
    store.sets.set([{ collectionId: 'c1', name: 'Base set', published: true, counts: {} }]);
    store.setsLoaded.set(true);
    const fixture = TestBed.createComponent(PackDetailsDialog);
    store.showDetail(shown);
    fixture.detectChanges();
    await fixture.whenStable();
    return document.body.textContent ?? '';
  }

  it('lets another brand admin review the odds, and warns about a rarity that runs short', async () => {
    const text = await render('reviewer',
      pack('READY_FOR_REVIEW', { slots: [slot(2, option('r1', 'Common', 10_000, 1))] }));

    expect(text).toContain('Base set');
    expect(text).toContain('Common 100%');
    expect(text).toContain('Not enough Common cards');
    expect(text).toContain('Approve');
  });

  it('tells the author that someone else has to review it', async () => {
    const text = await render('author', pack('READY_FOR_REVIEW'));

    expect(text).toContain('Waiting for another brand admin');
    expect(text).not.toContain('Approve');
  });
});
