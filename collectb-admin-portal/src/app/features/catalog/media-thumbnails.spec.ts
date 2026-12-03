import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { MediaThumbnailService } from './media-thumbnails';

describe('MediaThumbnailService', () => {
  function setup() {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), MediaThumbnailService],
    });
    const service = TestBed.inject(MediaThumbnailService);
    service.brandId = 'brand-1';
    return { service, http: TestBed.inject(HttpTestingController) };
  }

  const inAnHour = () => new Date(Date.now() + 3_600_000).toISOString();

  it('fetches a viewing URL once and then serves it from the cache', () => {
    const { service, http } = setup();

    expect(service.urlFor('a1')).toBeUndefined();
    expect(service.urlFor('a1')).toBeUndefined();
    http.expectOne('/api/v1/brands/brand-1/media-assets/a1/content-url')
      .flush({ url: 'https://cdn.example/a1.png', expiresAt: inAnHour() });

    expect(service.urlFor('a1')).toBe('https://cdn.example/a1.png');
    http.expectNone('/api/v1/brands/brand-1/media-assets/a1/content-url');
    http.verify();
  });

  it('shows the placeholder (null) when the storage cannot provide a URL', () => {
    const { service, http } = setup();

    service.urlFor('a1');
    http.expectOne('/api/v1/brands/brand-1/media-assets/a1/content-url')
      .flush('not supported', { status: 501, statusText: 'Not Implemented' });

    expect(service.urlFor('a1')).toBeNull();
    http.expectNone('/api/v1/brands/brand-1/media-assets/a1/content-url');
    http.verify();
  });

  it('asks again when the cached URL is about to expire', () => {
    const { service, http } = setup();
    service.urlFor('a1');
    http.expectOne('/api/v1/brands/brand-1/media-assets/a1/content-url')
      .flush({ url: 'https://cdn.example/old.png', expiresAt: new Date(Date.now() + 10_000).toISOString() });

    service.urlFor('a1');

    http.expectOne('/api/v1/brands/brand-1/media-assets/a1/content-url')
      .flush({ url: 'https://cdn.example/new.png', expiresAt: inAnHour() });
    expect(service.urlFor('a1')).toBe('https://cdn.example/new.png');
    http.verify();
  });

  it('keeps showing a URL it already has when a later refresh fails', () => {
    const { service, http } = setup();
    service.urlFor('a1');
    http.expectOne('/api/v1/brands/brand-1/media-assets/a1/content-url')
      .flush({ url: 'https://cdn.example/a1.png', expiresAt: new Date(Date.now() + 10_000).toISOString() });

    service.urlFor('a1');
    http.expectOne('/api/v1/brands/brand-1/media-assets/a1/content-url')
      .flush('boom', { status: 500, statusText: 'Server Error' });

    expect(service.urlFor('a1')).toBe('https://cdn.example/a1.png');
    http.verify();
  });

  it('does nothing without an asset or a brand', () => {
    const { service, http } = setup();
    expect(service.urlFor(null)).toBeNull();
    service.brandId = '';
    expect(service.urlFor('a1')).toBeNull();
    http.verify();
  });
});
