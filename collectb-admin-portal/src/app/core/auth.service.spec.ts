import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { OAuthService, provideOAuthClient } from 'angular-oauth2-oidc';
import { AuthService } from './auth.service';

/** SEC-08, through the real sign-in library: it used to write every token it got to the console. */
describe('AuthService', () => {
  afterEach(() => {
    vi.restoreAllMocks();
    sessionStorage.clear();
  });

  it('keeps tokens out of the browser console', async () => {
    const written: unknown[] = [];
    for (const level of ['log', 'debug', 'info', 'warn', 'error'] as const) {
      vi.spyOn(console, level).mockImplementation((...args) => void written.push(...args));
    }
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting(), provideOAuthClient()],
    });
    TestBed.inject(AuthService);
    const library = TestBed.inject(OAuthService);

    const renewed = library.refreshToken();
    TestBed.inject(HttpTestingController)
      .expectOne('/oauth2/token')
      .flush({ access_token: 'secret-access', refresh_token: 'secret-refresh', token_type: 'Bearer', expires_in: 900 });
    await renewed;

    expect(library.getAccessToken()).toBe('secret-access');
    expect(JSON.stringify(written)).not.toContain('secret-');
    library.stopAutomaticRefresh();
  });
});
