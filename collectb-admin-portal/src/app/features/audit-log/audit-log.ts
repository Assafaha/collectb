import { DatePipe } from '@angular/common';
import { HttpErrorResponse } from '@angular/common/http';
import { Component, DestroyRef, OnInit, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { FormsModule } from '@angular/forms';
import { ActivatedRoute, ParamMap, Router, RouterLink } from '@angular/router';
import { AgGridAngular } from 'ag-grid-angular';
import { AllCommunityModule, CellKeyDownEvent, ColDef, FullWidthCellKeyDownEvent, ModuleRegistry } from 'ag-grid-community';
import { ButtonModule } from 'primeng/button';
import { DialogModule } from 'primeng/dialog';
import { InputTextModule } from 'primeng/inputtext';
import { MessageModule } from 'primeng/message';
import { SelectModule } from 'primeng/select';
import { Subscription } from 'rxjs';
import { registerAgGridTheme } from '../../core/ag-grid-theme';
import { AuditApiService, AuditEntry, AuditEntryDetail, AuditFilter } from '../../core/audit-api.service';
import { CurrentUserService } from '../../core/current-user.service';
import { AuditDetailsCellRenderer } from './audit-details-cell-renderer';
import { AUDIT_ACTIONS, AUDIT_OBJECT_TYPES, auditLabel, fieldLabel } from './audit-labels';

ModuleRegistry.registerModules([AllCommunityModule]);
registerAgGridTheme();

const options = (values: string[]) =>
  values.map((value) => ({ value, label: auditLabel(value) })).sort((a, b) => a.label.localeCompare(b.label));

interface FilterForm {
  action: string | null;
  actorId: string;
  objectType: string | null;
  objectId: string;
  from: string;
  to: string;
}

const emptyForm = (): FilterForm => ({ action: null, actorId: '', objectType: null, objectId: '', from: '', to: '' });

/** The audit log (E-11), read-only and newest first. The server does the filtering and paging, so the grid's own
 *  sorting and filtering, which see only the loaded rows, are off. */
@Component({
  selector: 'app-audit-log',
  imports: [AgGridAngular, ButtonModule, DatePipe, DialogModule, FormsModule, InputTextModule, MessageModule, RouterLink,
    SelectModule],
  templateUrl: './audit-log.html',
  styleUrl: './audit-log.scss',
})
export class AuditLog implements OnInit {
  private readonly api = inject(AuditApiService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly destroyRef = inject(DestroyRef);

  /** The guide and the brand page are for platform admins; another reader of the log gets no dead links. */
  readonly platformAdmin = inject(CurrentUserService).isPlatformAdmin();
  readonly label = auditLabel;
  readonly actions = options(AUDIT_ACTIONS);
  readonly objectTypes = options(AUDIT_OBJECT_TYPES);

  readonly entries = signal<AuditEntry[]>([]);
  readonly nextCursor = signal<string | null>(null);
  readonly loading = signal(false);
  readonly errorMessage = signal<string | null>(null);
  /** What is wrong with the filter itself, before anything was asked of the server. */
  readonly filterMessage = signal<string | null>(null);

  readonly detailVisible = signal(false);
  readonly detail = signal<AuditEntryDetail | null>(null);
  readonly detailError = signal<string | null>(null);

  form = emptyForm();
  /** What the shown rows were asked for with; "Load more" goes on with it, whatever was typed since. */
  private applied: AuditFilter = {};
  private listRequest?: Subscription;
  private detailRequest?: Subscription;

  readonly defaultColDef: ColDef = { sortable: false, filter: false, resizable: true };
  readonly columnDefs: ColDef<AuditEntry>[] = [
    { field: 'occurredAt', headerName: 'Time', width: 175, valueFormatter: (p) => shortTime(p.value) },
    { field: 'action', headerName: 'What happened', flex: 3, minWidth: 170, tooltipValueGetter: (p) => auditLabel(p.value),
      valueFormatter: (p) => auditLabel(p.value) },
    {
      headerName: 'Who', flex: 2, minWidth: 120, tooltipValueGetter: (p) => p.data!.actorId,
      valueGetter: (p) => shortId(p.data!.actorId) ?? auditLabel(p.data!.actorType),
    },
    { field: 'outcome', headerName: 'Result', width: 110, valueFormatter: (p) => auditLabel(p.value) },
    {
      headerName: 'About', flex: 3, minWidth: 170, tooltipValueGetter: (p) => p.data!.objectId,
      valueGetter: (p) => about(p.data!),
    },
    {
      headerName: '', width: 105, pinned: 'right', cellRenderer: AuditDetailsCellRenderer,
      cellRendererParams: { onOpen: (entry: AuditEntry) => this.open(entry) },
    },
  ];

  readonly getRowId = (params: { data: AuditEntry }) => params.data.id;

  /** Searches for what the address asks for, now and when it changes, such as from the menu on this same page. */
  ngOnInit(): void {
    this.route.queryParamMap.pipe(takeUntilDestroyed(this.destroyRef)).subscribe((params) => this.search(params));
  }

  apply(): void {
    const { action, objectType } = this.form;
    const actorId = this.form.actorId.trim();
    const objectId = this.form.objectId.trim();
    this.listRequest?.unsubscribe();
    this.loading.set(false);
    this.entries.set([]);
    this.nextCursor.set(null);
    this.errorMessage.set(null);
    this.applied = {};
    const ids = [actorId, objectId].filter(Boolean);
    this.filterMessage.set(
      // checked here too, so that an e-mail address never gets into the address of a request
      ids.some((id) => !/^[A-Za-z0-9][A-Za-z0-9._:-]{0,63}$/.test(id))
        ? 'Enter an id, not a name or an e-mail address.'
        : ids.some((id) => /^[0-9a-f]{8}$/i.test(id))
        ? 'That is only the first part of an id. Open Details in a row to copy the whole id.'
        : objectId && !objectType
          ? 'Choose something in About first: an id needs its kind.'
          : null,
    );
    if (this.filterMessage()) {
      return;
    }
    this.applied = { action: action ?? undefined, actorId, objectType: objectType ?? undefined, objectId, from: iso(this.form.from), to: iso(this.form.to) };
    this.load(null);
  }

  clear(): void {
    this.show({});
  }

  loadMore(): void {
    if (!this.loading()) {
      this.load(this.nextCursor());
    }
  }

  /** The button inside a cell is not reached by Tab, so Enter on any cell of a row opens it. */
  onCellKeyDown(event: CellKeyDownEvent<AuditEntry> | FullWidthCellKeyDownEvent<AuditEntry>): void {
    const key = event.event as KeyboardEvent | null;
    // Enter on the button is already a click; opening twice would be recorded twice
    if (key?.key === 'Enter' && event.data && !(key.target instanceof HTMLButtonElement)) {
      this.open(event.data);
    }
  }

  open(entry: AuditEntry): void {
    this.detail.set(null);
    this.detailError.set(null);
    this.detailVisible.set(true);
    this.detailRequest?.unsubscribe();
    this.detailRequest = this.api.get(entry.id).subscribe({
      next: (detail) => this.detail.set(detail),
      error: (error: HttpErrorResponse) => this.detailError.set(reason(error)),
    });
  }

  showActor(entry: AuditEntry): void {
    this.show({ actorId: entry.actorId! });
  }

  showObject(entry: AuditEntry): void {
    this.show({ objectType: entry.objectType!, objectId: entry.objectId! });
  }

  /** Failed sign-ins name nobody under "Who", so a search for a person cannot find them. */
  showAccount(): void {
    this.show({ objectType: 'USER', objectId: this.applied.actorId! });
  }

  /** Whose entries the rows are, for somebody who came here by a link and sees only ids in the form. */
  showing(): string {
    const { actorId, objectType, objectId } = this.applied;
    return [
      actorId && `what ${shortId(actorId)} did`,
      objectId && `entries about ${auditLabel(objectType).toLowerCase()} ${shortId(objectId)}`,
    ].filter(Boolean).join(', limited to ');
  }

  /** The changed fields of an entry, each with its values before and after. */
  changes(entry: AuditEntry): { field: string; before: string; after: string }[] {
    const fields = new Set([...Object.keys(entry.before ?? {}), ...Object.keys(entry.after ?? {})]);
    const text = (state: AuditEntry['before'], field: string) => state?.[field]?.join(', ') || '—';
    return [...fields].sort().map((field) => ({
      field: fieldLabel(field), before: text(entry.before, field), after: text(entry.after, field),
    }));
  }

  missesSignIns(): boolean {
    return !!this.applied.actorId;
  }

  /** Searches through the address, so that a reload or the Back button shows the same. Never with something typed. */
  private show(ids: { actorId?: string; objectType?: string; objectId?: string }): void {
    this.detailVisible.set(false);
    const target = this.router.createUrlTree([], { relativeTo: this.route, queryParams: ids });
    if (this.router.serializeUrl(target) === this.router.url) {
      this.search(this.route.snapshot.queryParamMap); // the router would do nothing, while the form may say something else
    } else {
      void this.router.navigateByUrl(target);
    }
  }

  private search(params: ParamMap): void {
    this.form = { ...emptyForm(), ...fromAddress(params) };
    this.apply();
  }

  private load(cursor: string | null): void {
    this.loading.set(true);
    this.errorMessage.set(null);
    this.listRequest?.unsubscribe();
    this.listRequest = this.api.list(this.applied, cursor).subscribe({
      next: (page) => {
        this.entries.update((entries) => [...entries, ...page.items]);
        this.nextCursor.set(page.nextCursor);
        this.loading.set(false);
      },
      error: (error: HttpErrorResponse) => {
        this.errorMessage.set(reason(error));
        this.loading.set(false);
      },
    });
  }
}

/** Only ids are read from the address (E-12), so nobody is tempted to put a name or an e-mail address there. */
function fromAddress(params: ParamMap): Partial<FilterForm> {
  const objectType = params.get('objectType');
  return {
    actorId: params.get('actorId') ?? '',
    objectType: objectType && AUDIT_OBJECT_TYPES.includes(objectType) ? objectType : null,
    objectId: params.get('objectId') ?? '',
  };
}

/** The first part of a UUID, enough to tell rows apart; the details show it whole. */
function shortId(id: string | null): string | null {
  return id && /^[0-9a-f]{8}-[0-9a-f-]{27}$/i.test(id) ? id.slice(0, 8) : id;
}

function about(entry: AuditEntry): string {
  return entry.objectType ? [auditLabel(entry.objectType), shortId(entry.objectId)].filter(Boolean).join(' ') : '—';
}

function shortTime(time: string): string {
  return new Date(time).toLocaleString(undefined, { dateStyle: 'short', timeStyle: 'medium' });
}

/** A local date and time from the form as the instant the server compares with. */
function iso(local: string): string | undefined {
  return local ? new Date(local).toISOString() : undefined;
}

function reason(error: HttpErrorResponse): string {
  if (error.status === 403) {
    return 'You may not read the audit log. It needs a platform-wide role.';
  }
  if (error.status === 400 && typeof error.error === 'string' && error.error) {
    return `The filter was refused: ${error.error}`;
  }
  return 'The audit log could not be loaded. Try again.';
}
