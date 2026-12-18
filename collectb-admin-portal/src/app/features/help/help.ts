import { HttpClient } from '@angular/common/http';
import { Component, computed, inject, signal } from '@angular/core';
import { toObservable, toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { of } from 'rxjs';
import { catchError, map, startWith, switchMap } from 'rxjs/operators';
import { CurrentUserService } from '../../core/current-user.service';
import { GUIDES, Guide, visibleGuides } from './guides';
import { renderMarkdown } from './markdown';

@Component({
  selector: 'app-help',
  imports: [RouterLink],
  templateUrl: './help.html',
  styleUrl: './help.scss',
})
export class Help {
  private readonly currentUser = inject(CurrentUserService);
  private readonly http = inject(HttpClient);

  private readonly guideId = toSignal(inject(ActivatedRoute).paramMap.pipe(map((p) => p.get('guideId'))), {
    initialValue: null,
  });
  readonly loading = signal(true);
  readonly profileFailed = signal(false);
  readonly guides = computed<Guide[]>(() => {
    const me = this.currentUser.me();
    return me ? visibleGuides(GUIDES, me.roles, this.currentUser.isPlatformAdmin()) : [];
  });
  readonly selected = computed(() => this.guides().find((g) => g.id === this.guideId()) ?? null);
  readonly unknown = computed(() => !this.loading() && this.guideId() !== null && !this.selected());

  /** null while loading; empty string when the file could not be read */
  readonly content = toSignal(
    toObservable(this.selected).pipe(
      switchMap((guide) =>
        guide
          ? this.http.get(`/guides/${guide.id}.md`, { responseType: 'text' }).pipe(
              map(renderMarkdown),
              catchError(() => of('')),
              startWith(null),
            )
          : of(null),
      ),
    ),
    { initialValue: null },
  );

  constructor() {
    this.currentUser.ensureLoaded().subscribe((me) => {
      this.profileFailed.set(!me);
      this.loading.set(false);
    });
  }
}
