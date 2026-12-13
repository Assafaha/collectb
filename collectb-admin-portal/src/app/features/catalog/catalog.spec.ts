import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { CurrentUserService } from '../../core/current-user.service';
import { Catalog } from './catalog';

describe('Catalog page', () => {
  beforeAll(() => {
    // jsdom has no ResizeObserver, which PrimeNG's tab list uses
    vi.stubGlobal('ResizeObserver', class { observe() {} unobserve() {} disconnect() {} });
  });

  async function render(permissions: string[]) {
    TestBed.configureTestingModule({
      imports: [Catalog],
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => 'brand-1' } } } },
        {
          provide: CurrentUserService,
          useValue: {
            me: () => ({ userId: 'u1', permissions, catalogMfaRequired: false }),
            hasRecentStepUp: () => true,
            ensureLoaded: () => of(null),
          },
        },
      ],
    });
    const fixture = TestBed.createComponent(Catalog);
    const http = TestBed.inject(HttpTestingController);
    fixture.detectChanges();
    http.expectOne('/api/v1/brands/brand-1').flush({ brandId: 'brand-1', name: 'Pokemon', licenseStatus: 'ACTIVE' });
    http.expectOne('/api/v1/brands/brand-1/collections').flush([]);
    http.expectOne('/api/v1/brands/brand-1/media-assets').flush([]);
    http.expectOne('/api/v1/brands/brand-1/rarities').flush([]);
    fixture.detectChanges();
    await fixture.whenStable();
    fixture.detectChanges();
    http.verify();
    return fixture.nativeElement as HTMLElement;
  }

  const tabs = (root: HTMLElement) => Array.from(root.querySelectorAll('p-tab')).map((tab) => tab.textContent?.trim());

  it('organises the page into collections, media and (for approvers) a review queue', async () => {
    const root = await render(['COLLECTION:APPROVE']);

    expect(root.textContent).toContain('Manage collections, collectible templates and media');
    expect(tabs(root)).toEqual(['Collections & templates', 'Media (0)', 'Review queue (0)']);
  });

  it('hides the review queue from people who can neither approve nor publish', async () => {
    const root = await render(['COLLECTION:CREATE']);

    expect(tabs(root)).toEqual(['Collections & templates', 'Media (0)']);
    expect(root.textContent).toContain('No collections yet.');
  });
});
