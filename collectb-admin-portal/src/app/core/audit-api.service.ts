import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

/** Mirrors com.example.collectb.audit.AuditEventController.AuditEventResponse. */
export interface AuditEntry {
  id: string;
  occurredAt: string;
  action: string;
  outcome: string;
  actorType: string;
  actorId: string | null;
  objectType: string | null;
  objectId: string | null;
  brandId: string | null;
  correlationId: string;
  before: Record<string, string[]> | null;
  after: Record<string, string[]> | null;
}

/** One entry with what the list leaves out. The browser text is whatever the caller sent: text only. */
export interface AuditEntryDetail {
  event: AuditEntry;
  sourceIp: string | null;
  userAgent: string | null;
}

export interface AuditPage {
  items: AuditEntry[];
  nextCursor: string | null;
}

export interface AuditFilter {
  action?: string;
  actorId?: string;
  objectType?: string;
  objectId?: string;
  /** ISO times; `from` is included, `to` is not. */
  from?: string;
  to?: string;
}

/** Typed client for AuditEventController. Every call is itself recorded in the log. */
@Injectable({ providedIn: 'root' })
export class AuditApiService {
  private readonly http = inject(HttpClient);

  list(filter: AuditFilter, cursor: string | null): Observable<AuditPage> {
    let params = new HttpParams();
    for (const [name, value] of Object.entries({ ...filter, cursor })) {
      if (value) {
        params = params.set(name, value);
      }
    }
    return this.http.get<AuditPage>('/api/v1/audit-events', { params });
  }

  get(id: string): Observable<AuditEntryDetail> {
    return this.http.get<AuditEntryDetail>(`/api/v1/audit-events/${id}`);
  }
}
