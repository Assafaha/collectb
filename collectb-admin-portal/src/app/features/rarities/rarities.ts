import { HttpErrorResponse } from '@angular/common/http';
import { Component, OnInit, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { ConfirmationService } from 'primeng/api';
import { ButtonModule } from 'primeng/button';
import { ConfirmDialogModule } from 'primeng/confirmdialog';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { Observable } from 'rxjs';
import { BrandPortalApiService } from '../../core/api.service';
import { CurrentUserService } from '../../core/current-user.service';
import { Rarity } from '../../core/models';

/** A brand's rarity list, lowest first. Brand Admins change it; the API stays the authority. */
@Component({
  selector: 'app-rarities',
  imports: [FormsModule, RouterLink, ButtonModule, ConfirmDialogModule, InputTextModule, MessageModule],
  providers: [ConfirmationService],
  templateUrl: './rarities.html',
  styleUrl: './rarities.scss',
})
export class Rarities implements OnInit {
  private readonly api = inject(BrandPortalApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly confirmation = inject(ConfirmationService);
  readonly currentUser = inject(CurrentUserService);

  brandId = '';
  readonly rarities = signal<Rarity[]>([]);
  readonly loading = signal(true);
  readonly busy = signal(false);
  readonly errorMessage = signal<string | null>(null);
  readonly editingId = signal<string | null>(null);
  newName = '';
  editName = '';

  ngOnInit(): void {
    this.brandId = this.route.snapshot.paramMap.get('brandId') ?? '';
    this.currentUser.ensureLoaded().subscribe();
    this.load();
  }

  can(permission: string): boolean {
    return this.currentUser.me()?.permissions.includes(permission) ?? false;
  }

  load(): void {
    this.api.getRarities(this.brandId).subscribe({
      next: (rarities) => {
        this.rarities.set(rarities);
        this.loading.set(false);
        this.busy.set(false);
      },
      error: (error: HttpErrorResponse) => {
        this.loading.set(false);
        this.busy.set(false);
        this.fail(error);
      },
    });
  }

  add(): void {
    const name = this.newName.trim();
    if (name) {
      this.run(this.api.createRarity(this.brandId, name), () => (this.newName = ''));
    }
  }

  edit(rarity: Rarity): void {
    this.editName = rarity.name;
    this.editingId.set(rarity.rarityId);
  }

  saveName(rarity: Rarity): void {
    const name = this.editName.trim();
    if (name) {
      this.run(this.api.renameRarity(this.brandId, rarity.rarityId, name), () => this.editingId.set(null));
    }
  }

  /** `step` -1 moves towards the lowest level, +1 towards the highest. */
  move(index: number, step: -1 | 1): void {
    const ids = this.rarities().map((rarity) => rarity.rarityId);
    [ids[index], ids[index + step]] = [ids[index + step], ids[index]];
    this.run(this.api.reorderRarities(this.brandId, ids));
  }

  remove(rarity: Rarity): void {
    this.confirmation.confirm({
      header: 'Delete rarity',
      message: `Delete "${rarity.name}"?`,
      accept: () => this.run(this.api.deleteRarity(this.brandId, rarity.rarityId)),
    });
  }

  /** The list is reloaded either way; `busy` lasts until it arrives, so no click acts on the old order. */
  private run(operation: Observable<unknown>, done?: () => void): void {
    this.errorMessage.set(null);
    this.busy.set(true);
    operation.subscribe({
      next: () => {
        done?.();
        this.load();
      },
      error: (error: HttpErrorResponse) => {
        this.fail(error);
        this.load();
      },
    });
  }

  private fail(error: HttpErrorResponse): void {
    this.errorMessage.set(typeof error.error === 'string' && error.error ? error.error : 'The request failed.');
  }
}
