import { provideHttpClient } from '@angular/common/http';
import { provideRouter } from '@angular/router';
import { TestBed } from '@angular/core/testing';
import { provideOAuthClient } from 'angular-oauth2-oidc';
import { App } from './app';
import { AuthService } from './core/auth.service';
import { CurrentUserService } from './core/current-user.service';
import { Me } from './core/models';

describe('App', () => {
  beforeEach(async () => {
    await TestBed.configureTestingModule({
      imports: [App],
      providers: [provideHttpClient(), provideRouter([]), provideOAuthClient()],
    }).compileComponents();
  });

  it('should create the app', () => {
    const fixture = TestBed.createComponent(App);
    const app = fixture.componentInstance;
    expect(app).toBeTruthy();
  });

  it.each([[true, 1], [false, 0]])('offers the audit log only to its readers (%s)', (platformWide, links) => {
    const fixture = TestBed.createComponent(App);
    TestBed.inject(AuthService).isLoggedIn.set(true);
    TestBed.inject(CurrentUserService).me.set({ roles: [], permissions: ['AUDIT_EVENT:READ'], platformWide } as unknown as Me);
    fixture.detectChanges();
    expect(fixture.nativeElement.querySelectorAll('a[href="/audit-log"]')).toHaveLength(links);
  });
});
