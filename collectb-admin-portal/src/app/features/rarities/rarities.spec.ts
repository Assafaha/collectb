import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { ActivatedRoute, provideRouter } from '@angular/router';
import { of } from 'rxjs';
import { CurrentUserService } from '../../core/current-user.service';
import { Rarity } from '../../core/models';
import { Rarities } from './rarities';

const list: Rarity[] = [
  { rarityId: 'a', name: 'Common', sortOrder: 1 },
  { rarityId: 'b', name: 'Rare', sortOrder: 2 },
];
const url = '/api/v1/brands/brand-1';

function setup(permissions: string[]) {
  TestBed.configureTestingModule({
    providers: [
      provideRouter([]),
      provideHttpClient(),
      provideHttpClientTesting(),
      { provide: ActivatedRoute, useValue: { snapshot: { paramMap: { get: () => 'brand-1' } } } },
      { provide: CurrentUserService, useValue: { me: () => ({ permissions }), ensureLoaded: () => of(null) } },
    ],
  });
  const fixture = TestBed.createComponent(Rarities);
  fixture.detectChanges();
  const http = TestBed.inject(HttpTestingController);
  http.expectOne(`${url}/rarities`).flush(list);
  fixture.detectChanges();
  return { fixture, component: fixture.componentInstance, http, host: fixture.nativeElement as HTMLElement };
}

describe('Rarities', () => {
  it('is read-only without the permissions', () => {
    const { host } = setup(['RARITY:READ']);

    expect(host.querySelectorAll('.rarity-list li')).toHaveLength(2);
    expect(host.querySelectorAll('button')).toHaveLength(0);
  });

  it('sends the whole list in its new order and reloads', () => {
    const { component, http } = setup(['RARITY:READ', 'RARITY:UPDATE']);

    component.move(0, 1);
    const request = http.expectOne(`${url}/rarity-order`);
    expect(request.request.body).toEqual({ rarityIds: ['b', 'a'] });
    request.flush([]);
    http.expectOne(`${url}/rarities`).flush(list);
    http.verify();
  });

  it('shows why a change was refused and reloads the list', () => {
    const { component, http, fixture } = setup(['RARITY:READ', 'RARITY:CREATE']);
    component.newName = '  Rare ';

    component.add();
    const request = http.expectOne(`${url}/rarities`);
    expect(request.request.body).toEqual({ name: 'Rare' });
    request.flush('A rarity with that name already exists', { status: 409, statusText: 'Conflict' });
    http.expectOne(`${url}/rarities`).flush(list);
    fixture.detectChanges();

    expect(component.errorMessage()).toBe('A rarity with that name already exists');
    expect(component.newName).toBe('  Rare ');
  });
});
