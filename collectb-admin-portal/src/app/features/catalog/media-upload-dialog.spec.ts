import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { CatalogStore } from './catalog-store';
import { MediaUploadDialog } from './media-upload-dialog';

describe('MediaUploadDialog', () => {
  const ticket = {
    objectKey: 'brands/b/media/u/card.png',
    storageUri: 's3://bucket/brands/b/media/u/card.png',
    deliveryUri: 'https://cdn.example.com/brands/b/media/u/card.png',
    uploadUrl: 'https://bucket.s3.amazonaws.com/signed?X-Amz-Signature=abc',
    method: 'PUT',
    requiredHeaders: { 'content-type': 'image/png', 'x-amz-checksum-sha256': 'Zm9v', 'if-none-match': '*' },
    expiresAt: '2026-12-02T12:10:00Z',
  };

  function setup() {
    const store = { brandId: 'brand-1', uploadDialogOpen: signal(false), uploadFinished: vi.fn() };
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), { provide: CatalogStore, useValue: store }],
    });
    const fixture = TestBed.createComponent(MediaUploadDialog);
    return { store, component: fixture.componentInstance, http: TestBed.inject(HttpTestingController) };
  }

  /**
   * Waits for the request to be sent. The dialog hashes the file before the first request, which takes an
   * unpredictable time on a busy machine, so a fixed delay is not enough.
   */
  const nextRequest = async (http: HttpTestingController, url: string) => {
    const requests = await vi.waitFor(() => {
      const found = http.match(url);
      if (found.length === 0) {
        throw new Error(`No request to ${url} yet`);
      }
      return found;
    }, { timeout: 4000, interval: 5 });
    expect(requests).toHaveLength(1);
    return requests[0];
  };

  it('uploads straight to storage with the ticket headers and no bearer token, then registers the object', async () => {
    const { store, component, http } = setup();
    const file = new File(['hello'], 'card.png', { type: 'image/png' });
    component.uploadFile.set(file);
    component.uploadMedia();

    const ticketRequest = await nextRequest(http, '/api/v1/brands/brand-1/media-assets/upload-url');
    expect(ticketRequest.request.body).toEqual({
      fileName: 'card.png', contentType: 'image/png', sizeBytes: 5,
      checksum: '2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824',
    });
    ticketRequest.flush(ticket);

    const put = await nextRequest(http, ticket.uploadUrl);
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toBe(file);
    expect(put.request.headers.get('if-none-match')).toBe('*');
    expect(put.request.headers.get('x-amz-checksum-sha256')).toBe('Zm9v');
    expect(put.request.headers.has('Authorization')).toBe(false);
    put.flush('');

    const register = await nextRequest(http, '/api/v1/brands/brand-1/media-assets');
    expect(register.request.method).toBe('POST');
    expect(register.request.body).toMatchObject({
      assetType: 'ARTWORK', storageUri: ticket.storageUri, cdnUri: ticket.deliveryUri,
      contentType: 'image/png', fileSizeBytes: 5,
      checksum: '2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824',
    });
    register.flush({ mediaAssetId: 'new-asset' });

    expect(store.uploadFinished).toHaveBeenCalledWith({ mediaAssetId: 'new-asset' });
    expect(store.uploadDialogOpen()).toBe(false);
    expect(component.uploadStage()).toBe('idle');
    http.verify();
  });

  it('shows a clear message and does not register when storage rejects the upload', async () => {
    const { store, component, http } = setup();
    component.uploadFile.set(new File(['hello'], 'card.png', { type: 'image/png' }));
    component.uploadMedia();
    (await nextRequest(http, '/api/v1/brands/brand-1/media-assets/upload-url')).flush(ticket);
    (await nextRequest(http, ticket.uploadUrl)).flush('<Error/>', { status: 403, statusText: 'Forbidden' });

    expect(component.uploadError()).toContain('expired');
    expect(component.uploadStage()).toBe('idle');
    expect(store.uploadFinished).not.toHaveBeenCalled();
    http.expectNone('/api/v1/brands/brand-1/media-assets');
    http.verify();
  });

  it('shows the backend validation message when the upload ticket is refused', async () => {
    const { component, http } = setup();
    component.uploadFile.set(new File(['hello'], 'card.png', { type: 'image/png' }));
    component.uploadMedia();
    (await nextRequest(http, '/api/v1/brands/brand-1/media-assets/upload-url'))
      .flush('Media storage is not configured', { status: 503, statusText: 'Service Unavailable' });

    expect(component.uploadError()).toBe('Media storage is not configured');
    expect(component.uploadStage()).toBe('idle');
    http.verify();
  });

  it('sends only one ticket request when upload is pressed twice', async () => {
    const { component, http } = setup();
    component.uploadFile.set(new File(['hello'], 'card.png', { type: 'image/png' }));
    component.uploadMedia();
    component.uploadMedia();

    await nextRequest(http, '/api/v1/brands/brand-1/media-assets/upload-url');
    await new Promise((resolve) => setTimeout(resolve, 50));
    http.verify();
  });

  it('refuses an empty asset type before hashing or sending anything', () => {
    const { component, http } = setup();
    component.uploadFile.set(new File(['hello'], 'card.png', { type: 'image/png' }));
    component.uploadAssetType = '   ';
    component.uploadMedia();

    expect(component.uploadError()).toBe('Asset type is required.');
    expect(component.uploadStage()).toBe('idle');
    http.verify();
  });

  it('says the file was uploaded but not registered when registration fails after the upload', async () => {
    const { component, http } = setup();
    component.uploadFile.set(new File(['hello'], 'card.png', { type: 'image/png' }));
    component.uploadMedia();
    (await nextRequest(http, '/api/v1/brands/brand-1/media-assets/upload-url')).flush(ticket);
    (await nextRequest(http, ticket.uploadUrl)).flush('', { status: 200, statusText: 'OK' });
    (await nextRequest(http, '/api/v1/brands/brand-1/media-assets'))
      .flush('checksum does not match the object in media storage', { status: 400, statusText: 'Bad Request' });

    expect(component.uploadError()).toContain('uploaded but could not be registered');
    expect(component.uploadError()).toContain('checksum does not match');
    expect(component.uploadStage()).toBe('idle');
    expect(component.uploadFile()).not.toBeNull();
    http.verify();
  });

  it('explains that direct uploads are unavailable when the environment has no ticket support', async () => {
    const { component, http } = setup();
    component.uploadFile.set(new File(['hello'], 'card.png', { type: 'image/png' }));
    component.uploadMedia();
    (await nextRequest(http, '/api/v1/brands/brand-1/media-assets/upload-url'))
      .flush('The configured media storage does not support direct uploads', { status: 501, statusText: 'Not Implemented' });

    expect(component.uploadError()).toContain('not available');
    http.verify();
  });

  it('rejects an invalid file before anything is sent', () => {
    const { component, http } = setup();
    const input = document.createElement('input');
    Object.defineProperty(input, 'files', {
      value: { item: () => new File(['<svg/>'], 'x.svg', { type: 'image/svg+xml' }) },
    });
    component.onMediaFileSelected({ target: input } as unknown as Event);

    expect(component.uploadError()).toContain('Unsupported file type');
    expect(component.uploadFile()).toBeNull();
    component.uploadMedia();
    http.verify();
  });
});
