import { Component, ViewChild, effect, inject, signal, untracked } from '@angular/core';
import { FormsModule, NgForm } from '@angular/forms';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { CatalogTemplate, CatalogTemplateRequest } from '../../core/models';
import { CatalogStore } from './catalog-store';
import { MediaThumb, mediaFileName } from './media-thumb';

interface TraitRow {
  key: string;
  value: string;
}

interface TemplateForm {
  templateCode: string;
  displayName: string;
  rarityId: string;
  editionSize: number;
  metadataSchemaVersion: string;
  metadataUri: string;
  metadataHash: string;
  mediaAssetId: string;
}

/** Create, edit or clone a template in a dialog, with a thumbnail media picker and a key/value traits editor. */
@Component({
  selector: 'app-template-form-dialog',
  imports: [FormsModule, ButtonModule, DialogModule, InputTextModule, MediaThumb],
  templateUrl: './template-form-dialog.html',
  styleUrl: './catalog-forms.scss',
})
export class TemplateFormDialog {
  @ViewChild('templateNgForm') private ngForm?: NgForm;
  readonly store = inject(CatalogStore);
  readonly mediaFileName = mediaFileName;
  readonly traitError = signal<string | null>(null);
  form: TemplateForm = this.emptyForm();
  traits: TraitRow[] = [];

  constructor() {
    effect(() => {
      const dialog = this.store.templateDialog();
      untracked(() => {
        this.traitError.set(null);
        if (dialog?.item) {
          this.fill(dialog.item);
          if (dialog.mode === 'clone') {
            this.form.templateCode = `${dialog.item.templateCode}-COPY`.slice(0, 80);
            this.form.displayName = `${dialog.item.displayName} Copy`.slice(0, 200);
          }
        } else {
          this.form = this.emptyForm();
          this.traits = [];
        }
        // a reopened dialog must not show the previous attempt's validation errors
        this.ngForm?.resetForm(this.form);
      });
    });
  }

  title(): string {
    const mode = this.store.templateDialog()?.mode;
    return mode === 'clone' ? 'Clone template' : mode === 'edit' ? 'Edit template' : 'New template';
  }

  submitLabel(): string {
    const mode = this.store.templateDialog()?.mode;
    return mode === 'clone' ? 'Create clone' : mode === 'edit' ? 'Save changes' : 'Create template';
  }

  isClone(): boolean {
    return this.store.templateDialog()?.mode === 'clone';
  }

  close(): void {
    this.store.templateDialog.set(null);
  }

  selectMedia(mediaAssetId: string): void {
    this.form.mediaAssetId = mediaAssetId;
  }

  uploadNew(): void {
    this.store.openUpload((asset) => this.selectMedia(asset.mediaAssetId));
  }

  addTrait(): void {
    this.traits.push({ key: '', value: '' });
  }

  removeTrait(index: number): void {
    this.traits.splice(index, 1);
  }

  save(ngForm: NgForm): void {
    const dialog = this.store.templateDialog();
    if (!dialog) {
      return;
    }
    this.store.clearMessages();
    if (ngForm.invalid) {
      ngForm.form.markAllAsTouched();
      return;
    }
    const traits = this.collectTraits();
    if (traits === false) {
      return;
    }
    const request: CatalogTemplateRequest = {
      templateCode: this.form.templateCode,
      displayName: this.form.displayName,
      rarityId: this.form.rarityId || null,
      editionSize: Number(this.form.editionSize),
      metadataSchemaVersion: this.form.metadataSchemaVersion,
      metadataUri: this.form.metadataUri,
      metadataHash: this.form.metadataHash || null,
      mediaAssetId: this.form.mediaAssetId || null,
      traits,
    };
    this.store.saveTemplate(dialog, request).subscribe({
      next: () => this.close(),
      error: () => {
        // the store shows the error; keep the dialog open so the input is not lost
      },
    });
  }

  /** Rows to a map, ignoring completely empty rows; `false` (with a message) for a blank key or a duplicate. */
  private collectTraits(): Record<string, string> | null | false {
    this.traitError.set(null);
    const result: Record<string, string> = {};
    for (const row of this.traits) {
      const key = row.key.trim();
      if (!key && !row.value.trim()) {
        continue;
      }
      if (!key) {
        this.traitError.set('Every trait needs a name.');
        return false;
      }
      if (key in result) {
        this.traitError.set(`The trait "${key}" appears more than once.`);
        return false;
      }
      result[key] = row.value;
    }
    return Object.keys(result).length ? result : null;
  }

  private fill(template: CatalogTemplate): void {
    this.form = {
      templateCode: template.templateCode,
      displayName: template.displayName,
      rarityId: template.rarityId ?? '',
      editionSize: template.editionSize,
      metadataSchemaVersion: template.metadataSchemaVersion,
      metadataUri: template.metadataUri,
      metadataHash: template.metadataHash ?? '',
      mediaAssetId: template.mediaAssetId ?? '',
    };
    this.traits = Object.entries(template.traits ?? {}).map(([key, value]) => ({ key, value }));
  }

  private emptyForm(): TemplateForm {
    return {
      templateCode: '',
      displayName: '',
      rarityId: '',
      editionSize: 1,
      metadataSchemaVersion: '1.0',
      metadataUri: '',
      metadataHash: '',
      mediaAssetId: '',
    };
  }
}
