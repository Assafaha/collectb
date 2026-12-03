import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { CurrentUserService } from '../../core/current-user.service';
import { Catalog } from './catalog';

describe('Catalog template required fields', () => {
  it('marks missing fields after submit, clears corrected fields and resets on cancel', async () => {
    TestBed.configureTestingModule({
      imports: [Catalog],
      providers: [
        provideRouter([]), provideHttpClient(), provideHttpClientTesting(),
        { provide: CurrentUserService, useValue: { me: () => null, hasRecentStepUp: () => false } },
      ],
    });
    const init = vi.spyOn(Catalog.prototype, 'ngOnInit').mockImplementation(() => {});
    const fixture = TestBed.createComponent(Catalog);
    const component = fixture.componentInstance;
    vi.spyOn(component, 'can').mockReturnValue(true);
    vi.spyOn(component, 'canEditBrand').mockReturnValue(true);
    component.selectedCollection.set({
      collectionId: 'collection', brandId: 'brand', collectionCode: 'TEST', name: 'Test',
      description: null, releaseStatus: 'DRAFT', releaseStartAt: null, releaseEndAt: null,
      createdByUserId: 'creator', updatedByUserId: null, reviewedByUserId: null,
      reviewedAt: null, reviewComment: null, createdAt: '', updatedAt: '',
    });
    fixture.detectChanges();
    await fixture.whenStable();
    const element: HTMLElement = fixture.nativeElement;
    const form = element.querySelector<HTMLFormElement>('.catalog-template-form')!;
    const code = form.querySelector<HTMLInputElement>('[name="templateCode"]')!;
    expect(code.getAttribute('aria-invalid')).toBe('false');
    form.dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(code.getAttribute('aria-invalid')).toBe('true');
    expect(form.classList.contains('ng-submitted')).toBe(true);
    expect(form.querySelectorAll('.catalog-field-error')).toHaveLength(3);
    TestBed.inject(HttpTestingController).expectNone((request) => request.method === 'POST');
    code.value = '   ';
    code.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(code.getAttribute('aria-invalid')).toBe('true');
    code.value = 'VALID-CODE';
    code.dispatchEvent(new Event('input'));
    fixture.detectChanges();
    await fixture.whenStable();
    expect(code.getAttribute('aria-invalid')).toBe('false');
    component.startTemplate();
    fixture.detectChanges();
    await fixture.whenStable();
    expect(form.classList.contains('ng-submitted')).toBe(false);
    expect(form.querySelectorAll('.catalog-field-error')).toHaveLength(0);
    TestBed.inject(HttpTestingController).verify();
    init.mockRestore();
  });
});

describe('Catalog media upload', () => {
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
    TestBed.configureTestingModule({
      imports: [Catalog],
      providers: [
        provideRouter([]), provideHttpClient(), provideHttpClientTesting(),
        { provide: CurrentUserService, useValue: { me: () => null, hasRecentStepUp: () => false } },
      ],
    });
    vi.spyOn(Catalog.prototype, 'ngOnInit').mockImplementation(() => {});
    const fixture = TestBed.createComponent(Catalog);
    const component = fixture.componentInstance;
    component.brandId = 'brand-1';
    return { fixture, component, http: TestBed.inject(HttpTestingController) };
  }

  const settle = () => new Promise((resolve) => setTimeout(resolve, 20));

  it('uploads straight to storage with the ticket headers and no bearer token, then registers the object', async () => {
    const { component, http } = setup();
    const file = new File(['hello'], 'card.png', { type: 'image/png' });
    component.uploadFile.set(file);
    component.uploadMedia();
    await settle();

    const ticketRequest = http.expectOne('/api/v1/brands/brand-1/media-assets/upload-url');
    expect(ticketRequest.request.body).toEqual({
      fileName: 'card.png', contentType: 'image/png', sizeBytes: 5,
      checksum: '2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824',
    });
    ticketRequest.flush(ticket);
    await settle();

    const put = http.expectOne(ticket.uploadUrl);
    expect(put.request.method).toBe('PUT');
    expect(put.request.body).toBe(file);
    expect(put.request.headers.get('if-none-match')).toBe('*');
    expect(put.request.headers.get('x-amz-checksum-sha256')).toBe('Zm9v');
    expect(put.request.headers.has('Authorization')).toBe(false);
    put.flush('');
    await settle();

    const register = http.expectOne('/api/v1/brands/brand-1/media-assets');
    expect(register.request.method).toBe('POST');
    expect(register.request.body).toMatchObject({
      assetType: 'ARTWORK', storageUri: ticket.storageUri, cdnUri: ticket.deliveryUri,
      contentType: 'image/png', fileSizeBytes: 5,
      checksum: '2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824',
    });
    register.flush({});
    http.match('/api/v1/brands/brand-1/media-assets').forEach((request) => request.flush([]));

    expect(component.successMessage()).toContain('Uploaded and registered card.png');
    expect(component.uploadStage()).toBe('idle');
    expect(component.uploadFile()).toBeNull();
    http.verify();
  });

  it('shows a clear message and does not register when storage rejects the upload', async () => {
    const { component, http } = setup();
    component.uploadFile.set(new File(['hello'], 'card.png', { type: 'image/png' }));
    component.uploadMedia();
    await settle();
    http.expectOne('/api/v1/brands/brand-1/media-assets/upload-url').flush(ticket);
    await settle();
    http.expectOne(ticket.uploadUrl).flush('<Error/>', { status: 403, statusText: 'Forbidden' });

    expect(component.uploadError()).toContain('expired');
    expect(component.uploadStage()).toBe('idle');
    http.expectNone('/api/v1/brands/brand-1/media-assets');
    http.verify();
  });

  it('shows the backend validation message when the upload ticket is refused', async () => {
    const { component, http } = setup();
    component.uploadFile.set(new File(['hello'], 'card.png', { type: 'image/png' }));
    component.uploadMedia();
    await settle();
    http.expectOne('/api/v1/brands/brand-1/media-assets/upload-url')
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
    await settle();

    http.expectOne('/api/v1/brands/brand-1/media-assets/upload-url');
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
    await settle();
    http.expectOne('/api/v1/brands/brand-1/media-assets/upload-url').flush(ticket);
    await settle();
    http.expectOne(ticket.uploadUrl).flush('', { status: 200, statusText: 'OK' });
    await settle();
    http.expectOne('/api/v1/brands/brand-1/media-assets')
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
    await settle();
    http.expectOne('/api/v1/brands/brand-1/media-assets/upload-url')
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

describe('Catalog review buttons', () => {
  const collection = {
    collectionId: 'c1', brandId: 'brand', collectionCode: 'TEST', name: 'Test', description: null,
    releaseStatus: 'READY_FOR_REVIEW', releaseStartAt: null, releaseEndAt: null,
    createdByUserId: 'author', updatedByUserId: 'editor', reviewedByUserId: null,
    reviewedAt: null, reviewComment: null, createdAt: '', updatedAt: '',
  };

  async function render(userId: string): Promise<HTMLElement> {
    TestBed.configureTestingModule({
      imports: [Catalog],
      providers: [
        provideRouter([]), provideHttpClient(), provideHttpClientTesting(),
        { provide: CurrentUserService, useValue: { me: () => ({ userId, permissions: [] }), hasRecentStepUp: () => true } },
      ],
    });
    vi.spyOn(Catalog.prototype, 'ngOnInit').mockImplementation(() => {});
    const fixture = TestBed.createComponent(Catalog);
    vi.spyOn(fixture.componentInstance, 'can').mockReturnValue(true);
    vi.spyOn(fixture.componentInstance, 'canEditBrand').mockReturnValue(true);
    fixture.componentInstance.loading.set(false);
    fixture.componentInstance.collections.set([collection]);
    fixture.detectChanges();
    await fixture.whenStable();
    return fixture.nativeElement;
  }

  const labels = (root: HTMLElement) => Array.from(root.querySelectorAll('p-button')).map((b) => b.getAttribute('label'));

  it('hides Approve and Request changes from the creator and last editor, with an explanation', async () => {
    for (const userId of ['author', 'editor']) {
      TestBed.resetTestingModule();
      const root = await render(userId);
      expect(labels(root)).not.toContain('Approve');
      expect(labels(root)).not.toContain('Request changes');
      expect(root.textContent).toContain('someone else must review it');
    }
  });

  it('shows Approve and Request changes to an independent reviewer', async () => {
    TestBed.resetTestingModule();
    const root = await render('reviewer');
    expect(labels(root)).toContain('Approve');
    expect(labels(root)).toContain('Request changes');
    expect(root.textContent).not.toContain('someone else must review it');
  });
});
