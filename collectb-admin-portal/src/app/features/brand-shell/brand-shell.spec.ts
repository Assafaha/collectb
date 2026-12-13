import { Component } from '@angular/core';
import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter, withRouterConfig } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { inject } from '@angular/core';
import { routes } from '../../app.routes';
import { BrandShell } from './brand-shell';

/** Stands in for a section, showing the brand id it receives from its parent route. */
@Component({ template: 'section of {{ brandId }}' })
class Section {
  readonly brandId = inject(ActivatedRoute).snapshot.paramMap.get('brandId');
}

describe('BrandShell', () => {
  const sections = routes.find((route) => route.path === 'brands/:brandId')!.children!;

  async function open(url: string) {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter(
          [
            {
              path: 'brands/:brandId',
              component: BrandShell,
              children: sections.map((section) => ({ path: section.path, component: Section })),
            },
          ],
          withRouterConfig({ paramsInheritanceStrategy: 'always' }),
        ),
      ],
    });
    const harness = await RouterTestingHarness.create(url);
    TestBed.inject(HttpTestingController)
      .expectOne('/api/v1/brands/brand-1')
      .flush({ brandId: 'brand-1', brandCode: 'PKM', name: 'Pokemon', licenseStatus: 'ACTIVE' });
    await harness.fixture.whenStable();
    return harness.routeNativeElement as HTMLElement;
  }

  it('keeps the four sections at their addresses', () => {
    expect(sections.map((section) => section.path)).toEqual(['', 'catalog', 'rarities', 'packs']);
  });

  it('names the brand and marks only the open section', async () => {
    const root = await open('/brands/brand-1/packs');

    expect(root.querySelector('h1')?.textContent).toContain('Pokemon');
    const links = Array.from(root.querySelectorAll<HTMLAnchorElement>('nav a'));
    expect(links.map((link) => link.getAttribute('href'))).toEqual([
      '/brands/brand-1/catalog',
      '/brands/brand-1/rarities',
      '/brands/brand-1/packs',
      '/brands/brand-1',
    ]);
    expect(links.filter((link) => link.getAttribute('aria-current') === 'page').map((link) => link.textContent?.trim()))
      .toEqual(['Packs']);
    expect(root.textContent).toContain('section of brand-1');
  });

  it('marks team access on the brand address itself', async () => {
    const root = await open('/brands/brand-1');

    expect(root.querySelector('nav a.active')?.textContent?.trim()).toBe('Team access');
  });
});
