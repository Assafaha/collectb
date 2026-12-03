import { HttpErrorResponse, HttpEventType } from '@angular/common/http';
import { Component, DestroyRef, ElementRef, ViewChild, computed, effect, inject, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { filter, from, map, switchMap, tap } from 'rxjs';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { ProgressBarModule } from 'primeng/progressbar';
import { BrandPortalApiService } from '../../core/api.service';
import { mediaContentType, sha256Hex, storageUploadErrorMessage, validateMediaFile } from '../../core/media-upload';
import { CatalogStore } from './catalog-store';

/**
 * Upload a media file: hash it in the browser, get an upload ticket, PUT it straight to storage and register it (the
 * platform verifies the object). The "register an existing object" form stays available as an advanced option.
 */
@Component({
  selector: 'app-media-upload-dialog',
  imports: [FormsModule, ButtonModule, DialogModule, InputTextModule, MessageModule, ProgressBarModule],
  templateUrl: './media-upload-dialog.html',
  styleUrl: './catalog-forms.scss',
})
export class MediaUploadDialog {
  @ViewChild('mediaFileInput') private mediaFileInput?: ElementRef<HTMLInputElement>;
  private readonly destroyRef = inject(DestroyRef);
  private readonly api = inject(BrandPortalApiService);
  readonly store = inject(CatalogStore);

  readonly uploadFile = signal<File | null>(null);
  readonly uploadError = signal<string | null>(null);
  readonly uploadStage = signal<'idle' | 'hashing' | 'requesting' | 'uploading' | 'registering'>('idle');
  readonly uploadProgress = signal(0);
  readonly uploadBusy = computed(() => this.uploadStage() !== 'idle');
  uploadAssetType = 'ARTWORK';

  readonly registerError = signal<string | null>(null);
  readonly mediaForm = { assetType: 'ARTWORK', storageUri: '', cdnUri: '', contentType: '', checksum: '', fileSizeBytes: '' };

  constructor() {
    effect(() => {
      if (this.store.uploadDialogOpen()) {
        untracked(() => this.reset());
      }
    });
  }

  close(): void {
    if (!this.uploadBusy()) {
      this.store.uploadDialogOpen.set(false);
    }
  }

  /** Validates and remembers the chosen file; nothing is sent until the user presses Upload. */
  onMediaFileSelected(event: Event): void {
    const input = event.target as HTMLInputElement;
    const file = input.files?.item(0) ?? null;
    this.uploadError.set(file ? validateMediaFile(file) : null);
    this.uploadFile.set(file && !this.uploadError() ? file : null);
    this.uploadProgress.set(0);
  }

  uploadMedia(): void {
    const file = this.uploadFile();
    if (!file || this.uploadBusy()) {
      return;
    }
    const assetType = this.uploadAssetType.trim();
    if (!assetType) {
      this.uploadError.set('Asset type is required.');
      return;
    }
    const brandId = this.store.brandId;
    const contentType = mediaContentType(file);
    this.uploadError.set(null);
    this.uploadProgress.set(0);
    this.uploadStage.set('hashing');
    const failUpload = (message: string) => {
      this.uploadError.set(message);
      this.uploadStage.set('idle');
    };
    from(sha256Hex(file)).pipe(
      tap(() => this.uploadStage.set('requesting')),
      switchMap((checksum) =>
        this.api.createMediaUpload(brandId, { fileName: file.name, contentType, sizeBytes: file.size, checksum })
          .pipe(map((ticket) => ({ ticket, checksum }))),
      ),
      tap(() => this.uploadStage.set('uploading')),
      switchMap(({ ticket, checksum }) =>
        this.api.uploadToStorage(ticket, file).pipe(
          tap((event) => {
            if (event.type === HttpEventType.UploadProgress && event.total) {
              this.uploadProgress.set(Math.round((100 * event.loaded) / event.total));
            }
          }),
          filter((event) => event.type === HttpEventType.Response),
          map(() => ({ ticket, checksum })),
        ),
      ),
      tap(() => {
        this.uploadProgress.set(100);
        this.uploadStage.set('registering');
      }),
      switchMap(({ ticket, checksum }) =>
        this.api.registerMediaAsset(brandId, {
          assetType,
          storageUri: ticket.storageUri,
          cdnUri: ticket.deliveryUri,
          contentType,
          checksum,
          fileSizeBytes: file.size,
        }),
      ),
    ).pipe(takeUntilDestroyed(this.destroyRef)).subscribe({
      next: (asset) => {
        this.uploadStage.set('idle');
        this.store.uploadDialogOpen.set(false);
        this.store.uploadFinished(asset);
      },
      error: (error: HttpErrorResponse) => {
        const stage = this.uploadStage();
        if (stage === 'uploading') {
          failUpload(storageUploadErrorMessage(error.status));
        } else if (stage === 'registering') {
          failUpload(
            'The file was uploaded but could not be registered: '
              + (typeof error.error === 'string' && error.error ? error.error : error.message || 'unknown error')
              + '. Choose the file and upload again.',
          );
        } else if (error.status === 501) {
          failUpload("Direct uploads are not available on this environment's media storage.");
        } else {
          failUpload(
            typeof error.error === 'string' && error.error ? error.error : error.message || 'The upload failed.',
          );
        }
      },
    });
  }

  registerMedia(): void {
    this.registerError.set(null);
    const fileSize = this.mediaForm.fileSizeBytes ? Number(this.mediaForm.fileSizeBytes) : null;
    this.api.registerMediaAsset(this.store.brandId, {
      assetType: this.mediaForm.assetType,
      storageUri: this.mediaForm.storageUri,
      cdnUri: this.mediaForm.cdnUri || null,
      contentType: this.mediaForm.contentType || null,
      checksum: this.mediaForm.checksum,
      fileSizeBytes: fileSize,
    }).subscribe({
      next: (asset) => {
        this.store.uploadDialogOpen.set(false);
        this.store.uploadFinished(asset);
      },
      error: (error: HttpErrorResponse) =>
        this.registerError.set(
          typeof error.error === 'string' && error.error ? error.error : error.message || 'The registration failed.',
        ),
    });
  }

  private reset(): void {
    this.uploadFile.set(null);
    this.uploadError.set(null);
    this.uploadProgress.set(0);
    this.uploadStage.set('idle');
    this.registerError.set(null);
    Object.assign(this.mediaForm, { storageUri: '', cdnUri: '', contentType: '', checksum: '', fileSizeBytes: '' });
    if (this.mediaFileInput) {
      this.mediaFileInput.nativeElement.value = '';
    }
  }
}
