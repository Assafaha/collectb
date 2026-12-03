import { Component, effect, inject, untracked } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { TextareaModule } from 'primeng/textarea';
import { CatalogStore, ReviewDecision } from './catalog-store';

/** Approve a submitted collection or template, or send it back with a comment. */
@Component({
  selector: 'app-review-dialog',
  imports: [FormsModule, ButtonModule, DialogModule, TextareaModule],
  templateUrl: './review-dialog.html',
  styleUrl: './catalog-forms.scss',
})
export class ReviewDialog {
  readonly store = inject(CatalogStore);
  comment = '';

  constructor() {
    effect(() => {
      this.store.reviewDialog();
      untracked(() => (this.comment = ''));
    });
  }

  name(): string {
    const target = this.store.reviewDialog();
    if (!target) {
      return '';
    }
    return target.kind === 'collection' ? target.item.name : target.item.displayName;
  }

  close(): void {
    this.store.reviewDialog.set(null);
  }

  decide(decision: ReviewDecision): void {
    const target = this.store.reviewDialog();
    if (!target) {
      return;
    }
    const comment = this.comment.trim() || null;
    if (decision === 'REQUEST_CHANGES' && !comment) {
      return;
    }
    if (target.kind === 'collection') {
      this.store.reviewCollection(target.item, decision, comment);
    } else {
      this.store.reviewTemplate(target.item, decision, comment);
    }
    this.close();
  }
}
