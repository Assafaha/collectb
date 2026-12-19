import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, convertToParamMap, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { CurrentUserService } from '../../core/current-user.service';
import { Guide, visibleGuides } from './guides';
import { Help } from './help';
import { renderMarkdown } from './markdown';

const guide = (id: string, audience: Guide['audience']): Guide => ({ id, audience, title: id, summary: '' });
const all = [guide('any', 'everyone'), guide('brand', 'brand'), guide('platform', 'platform')];
const ids = (guides: Guide[]) => guides.map((g) => g.id);

describe('visibleGuides', () => {
  it('never shows platform guides to a brand user', () => {
    expect(ids(visibleGuides(all, ['BRAND_ADMIN'], false))).toEqual(['any', 'brand']);
  });

  it('shows only general guides to a user with no brand role', () => {
    expect(ids(visibleGuides(all, ['COLLECTOR'], false))).toEqual(['any']);
  });

  it('shows everything to a platform admin', () => {
    expect(ids(visibleGuides(all, [], true))).toEqual(['any', 'brand', 'platform']);
  });
});

describe('renderMarkdown', () => {
  it('renders headings, lists, emphasis and links', () => {
    const html = renderMarkdown('# Title\n\n1. **One**\n2. [Two](/help)\n\nText with `code`.');
    expect(html).toContain('<h1>Title</h1>');
    expect(html).toContain('<ol>\n<li><strong>One</strong></li>\n<li><a href="/help">Two</a></li>\n</ol>');
    expect(html).toContain('<p>Text with <code>code</code>.</p>');
  });

  it('keeps one numbered list across wrapped and spaced steps', () => {
    const html = renderMarkdown('1. A long\n   step\n\n2. Next');
    expect(html).toBe('<ol>\n<li>A long step</li>\n<li>Next</li>\n</ol>');
  });

  it('formats nothing inside code', () => {
    expect(renderMarkdown('`**x**`')).toBe('<p><code>**x**</code></p>');
  });

  it('shows raw HTML as text and does not link unsafe addresses', () => {
    const html = renderMarkdown('<img src=x> [bad](javascript:alert(1))');
    expect(html).toContain('&lt;img src=x&gt;');
    expect(html).not.toContain('<a ');
  });
});

describe('Help', () => {
  function setup(guideId: string | null, profile: object | null = {}) {
    TestBed.configureTestingModule({
      imports: [Help],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideRouter([]),
        { provide: ActivatedRoute, useValue: { paramMap: of(convertToParamMap(guideId ? { guideId } : {})) } },
        {
          provide: CurrentUserService,
          useValue: {
            me: signal({ roles: ['BRAND_EDITOR'], permissions: [] }),
            isPlatformAdmin: () => false,
            ensureLoaded: () => of(profile),
          },
        },
      ],
    });
    const fixture = TestBed.createComponent(Help);
    fixture.detectChanges();
    return { fixture, http: TestBed.inject(HttpTestingController) };
  }

  it('says so when the profile cannot be loaded', () => {
    const { fixture } = setup(null, null);
    expect(fixture.nativeElement.textContent).toContain('Help could not be loaded');
  });

  it('says so when the guide file cannot be read', async () => {
    const { fixture, http } = setup('using-help');
    await fixture.whenStable();
    http.expectOne('/guides/using-help.md').flush('', { status: 404, statusText: 'Not Found' });
    fixture.detectChanges();
    expect(fixture.nativeElement.textContent).toContain('This guide could not be loaded');
  });

  it('lists the guides for the user', () => {
    const { fixture } = setup(null);
    expect(fixture.nativeElement.textContent).toContain('Using Help');
  });

  it('loads and renders the chosen guide', async () => {
    const { fixture, http } = setup('using-help');
    await fixture.whenStable();
    http.expectOne('/guides/using-help.md').flush('## Finding a guide');
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelector('article h2').textContent).toBe('Finding a guide');
  });

  it('asks for no file when the guide is not one of theirs', () => {
    const { fixture, http } = setup('nope');
    expect(fixture.nativeElement.textContent).toContain('no such guide');
    http.verify();
  });
});
