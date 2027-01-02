import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { AuditEntry } from '../../core/audit-api.service';
import { AuditLog } from './audit-log';
import { auditLabel } from './audit-labels';

const url = '/api/v1/audit-events';
const entry = (id: string): AuditEntry => ({
  id, occurredAt: '2026-12-31T10:00:00Z', action: 'ROLE_ASSIGNED', outcome: 'SUCCESS', actorType: 'USER',
  actorId: 'admin-1', objectType: 'USER', objectId: 'user-1', brandId: null, correlationId: 'request-1',
  before: null, after: { role: ['BRAND_ADMIN', 'BRAND_EDITOR'] },
});

function setup() {
  TestBed.configureTestingModule({ providers: [provideRouter([]), provideHttpClient(), provideHttpClientTesting()] });
  const fixture = TestBed.createComponent(AuditLog);
  fixture.detectChanges();
  const http = TestBed.inject(HttpTestingController);
  return { fixture, component: fixture.componentInstance, http, host: fixture.nativeElement as HTMLElement };
}

const none = { items: [], nextCursor: null };

async function open(address: string) {
  TestBed.configureTestingModule({
    providers: [provideRouter([{ path: 'audit-log', component: AuditLog }]), provideHttpClient(), provideHttpClientTesting()],
  });
  const harness = await RouterTestingHarness.create();
  const page = await harness.navigateByUrl(address, AuditLog);
  return { harness, page, http: TestBed.inject(HttpTestingController) };
}

describe('AuditLog', () => {
  it('sends only the filters that are filled in, with local times as instants', () => {
    const { component, http } = setup();
    http.expectOne(url).flush({ items: [], nextCursor: null });

    component.form = { ...component.form, action: 'LOGIN_FAILED', actorId: ' a ', from: '2026-12-31T10:00' };
    component.apply();

    const params = http.expectOne((r) => r.url === url).request.params;
    expect(params.keys().sort()).toEqual(['action', 'actorId', 'from']);
    expect(params.get('actorId')).toBe('a');
    expect(params.get('from')).toBe(new Date('2026-12-31T10:00').toISOString());
  });

  it('loads older entries with the cursor and the filter the rows were found with', () => {
    const { component, http } = setup();
    component.form.action = 'ROLE_ASSIGNED';
    component.apply();
    http.expectOne(`${url}?action=ROLE_ASSIGNED`).flush({ items: [entry('1')], nextCursor: 'next' });

    component.form.action = 'LOGOUT'; // typed, not searched
    component.loadMore();
    http.expectOne(`${url}?action=ROLE_ASSIGNED&cursor=next`).flush({ items: [entry('2')], nextCursor: null });

    expect(component.entries().map((e) => e.id)).toEqual(['1', '2']);
    expect(component.nextCursor()).toBeNull();
  });

  it('drops the answer to an older search', () => {
    const { component, http } = setup();
    const first = http.expectOne(url);
    component.apply();

    expect(first.cancelled).toBe(true);
  });

  it('searches for the ids in its address, and again when the address changes', async () => {
    const { page, http, harness } = await open('/audit-log?actorId=admin-1');
    http.expectOne(`${url}?actorId=admin-1`).flush(none);
    expect(page.form.actorId).toBe('admin-1');

    await harness.navigateByUrl('/audit-log?objectType=USER&objectId=user-1');
    http.expectOne(`${url}?objectType=USER&objectId=user-1`).flush(none);
    expect(page.form.actorId).toBe('');

    page.clear();
    await harness.fixture.whenStable();
    http.expectOne(url).flush(none);
    expect(TestBed.inject(Router).url).toBe('/audit-log');
  });

  it('asks nothing of the server for an address without a plain id and its kind', async () => {
    const { page, http, harness } = await open('/audit-log?actorId=somebody@example.com');
    http.expectNone((r) => r.url === url);
    expect(page.filterMessage()).toContain('not a name or an e-mail address');

    await harness.navigateByUrl('/audit-log?objectType=PIZZA&objectId=user-1');
    http.expectNone((r) => r.url === url);
    expect(page.filterMessage()).toContain('About');
  });

  it('asks for the kind when only an id is given, and searches nothing', () => {
    const { component, http } = setup();
    http.expectOne(url).flush({ items: [], nextCursor: null });
    component.form.objectId = 'user-1';
    component.apply();

    http.expectNone((r) => r.url === url);
    expect(component.filterMessage()).toContain('About');
  });

  it('says so when only the first part of an id is given, instead of finding nothing', () => {
    const { component, http } = setup();
    http.expectOne(url).flush({ items: [entry('1')], nextCursor: null });
    component.form.actorId = '6dbf9ac2';
    component.apply();

    http.expectNone((r) => r.url === url);
    expect(component.filterMessage()).toContain('first part');
    expect(component.entries()).toEqual([]);
  });

  it('keeps the rows when loading older ones fails, and tries again from the same place', () => {
    const { component, http } = setup();
    http.expectOne(url).flush({ items: [entry('1')], nextCursor: 'next' });
    component.loadMore();
    http.expectOne(`${url}?cursor=next`).flush('', { status: 500, statusText: 'Error' });

    expect(component.entries()).toHaveLength(1);
    expect(component.errorMessage()).toBeTruthy();
    component.loadMore();
    http.expectOne(`${url}?cursor=next`);
  });

  it('a new search cancels the older entries still being loaded', () => {
    const { component, http } = setup();
    http.expectOne(url).flush({ items: [entry('1')], nextCursor: 'next' });
    component.loadMore();
    const older = http.expectOne(`${url}?cursor=next`);
    component.apply();
    expect(older.cancelled).toBe(true);
    http.expectOne(url).flush({ items: [entry('2')], nextCursor: null });
    expect(component.entries().map((e) => e.id)).toEqual(['2']);
  });

  it('searches on from an entry through the address, says whose entries these are, and what Who leaves out', async () => {
    const { page, http, harness } = await open('/audit-log');
    const text = () => (harness.fixture.detectChanges(), harness.routeNativeElement!.textContent);
    http.expectOne(url).flush(none);
    expect(text()).not.toContain('Showing only');

    page.form.action = 'LOGOUT';
    page.showObject(entry('1'));
    await harness.fixture.whenStable();
    http.expectOne(`${url}?objectType=USER&objectId=user-1`).flush(none);
    expect(TestBed.inject(Router).url).toBe('/audit-log?objectType=USER&objectId=user-1');
    expect(text()).toContain('Showing only entries about user user-1.');
    expect(text()).not.toContain('Failed sign-ins are not listed');

    page.showActor(entry('1'));
    await harness.fixture.whenStable();
    http.expectOne(`${url}?actorId=admin-1`).flush(none);
    expect(text()).toContain('Showing only what admin-1 did.');
    expect(text()).toContain('Failed sign-ins are not listed');

    page.showAccount();
    await harness.fixture.whenStable();
    http.expectOne(`${url}?objectType=USER&objectId=admin-1`).flush(none);
  });

  it('searches again when the address already is the one asked for', async () => {
    const { page, http, harness } = await open('/audit-log?actorId=admin-1');
    http.expectOne(`${url}?actorId=admin-1`).flush(none);
    page.form.actorId = 'admin-2';
    page.apply();
    http.expectOne(`${url}?actorId=admin-2`).flush(none);

    page.showActor(entry('1'));
    await harness.fixture.whenStable();
    http.expectOne(`${url}?actorId=admin-1`).flush(none);
    expect(page.form.actorId).toBe('admin-1');
  });

  it('never sends an e-mail address', () => {
    const { component, http } = setup();
    http.expectOne(url).flush({ items: [], nextCursor: null });
    component.form.actorId = 'someone@example.com';
    component.apply();

    http.expectNone((r) => r.url === url);
    expect(component.filterMessage()).toContain('not a name or an e-mail address');
  });

  it('opens an entry with Enter', () => {
    const { component, http } = setup();
    http.expectOne(url).flush({ items: [entry('1')], nextCursor: null });
    const press = (key: string) =>
      component.onCellKeyDown({ event: new KeyboardEvent('keydown', { key }), data: entry('1') } as never);
    press('ArrowDown');
    http.expectNone(`${url}/1`);
    press('Enter');
    http.expectOne(`${url}/1`);
  });

  it('shows the browser text as text, never as HTML', async () => {
    const { component, http, fixture } = setup();
    http.expectOne(url).flush({ items: [], nextCursor: null });
    const userAgent = '<img src=x onerror="alert(1)"><b>Browser</b>';
    component.open(entry('1'));
    http.expectOne(`${url}/1`).flush({ event: entry('1'), sourceIp: '192.0.2.1', userAgent });
    fixture.detectChanges();
    await fixture.whenStable();

    const shown = document.querySelector('.user-agent')!;
    expect(shown.textContent).toBe(userAgent);
    expect(shown.children).toHaveLength(0);
  });

  it('lists what changed, field by field', () => {
    const { component } = setup();
    expect(component.changes({ ...entry('1'), before: { role: ['A'], scope: ['B'] } })).toEqual([
      { field: 'Role', before: 'A', after: 'BRAND_ADMIN, BRAND_EDITOR' },
      { field: 'Scope', before: 'B', after: '—' },
    ]);
  });

  it('says why the log cannot be read', () => {
    const { http, fixture, host } = setup();
    http.expectOne(url).flush('', { status: 403, statusText: 'Forbidden' });
    fixture.detectChanges();
    expect(host.textContent).toContain('platform-wide role');
    expect(host.textContent).not.toContain('No entries match');
  });
});

describe('auditLabel', () => {
  it('reads well, also for a value it does not know', () => {
    expect(auditLabel('LOGIN_FAILED')).toBe('Sign-in failed');
    expect(auditLabel('SOMETHING_NEW')).toBe('Something new');
    expect(auditLabel(null)).toBe('—');
  });
});
