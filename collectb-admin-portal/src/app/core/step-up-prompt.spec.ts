import { TestBed } from '@angular/core/testing';
import { HttpClient } from '@angular/common/http';
import { OAuthService } from 'angular-oauth2-oidc';
import { describe, expect, it, vi } from 'vitest';
import { AuthService } from './auth.service';
import { CurrentUserService } from './current-user.service';
import { StepUpPrompt } from './step-up-prompt';
import type { Me } from './models';

const me = (over: Partial<Me>): Me => ({
  userId: 'u', email: 'a@b.c', displayName: 'A', actorType: 'BRAND_USER', roles: [], permissions: [],
  authStrength: 'pwd', catalogMfaRequired: true, stepUpValidUntil: null, platformWide: false, ...over,
});

describe('step-up (M-03)', () => {
  it('counts a second factor only inside its window', () => {
    const users = TestBed.inject(CurrentUserService);
    const now = Date.now() / 1000;
    users.me.set(me({ authStrength: 'mfa_pwd', stepUpValidUntil: now + 300 }));
    expect(users.hasRecentStepUp()).toBe(true);
    users.me.set(me({ authStrength: 'mfa_pwd', stepUpValidUntil: now - 5 }));
    expect(users.hasRecentStepUp()).toBe(false);
    users.me.set(me({ authStrength: 'mfa_pwd', stepUpValidUntil: null }));
    expect(users.hasRecentStepUp()).toBe(false);
    users.me.set(me({ authStrength: 'pwd', stepUpValidUntil: now + 300 }));
    expect(users.hasRecentStepUp()).toBe(false);
  });

  it('the button asks the sign-in for a second factor', () => {
    const stepUp = vi.fn();
    TestBed.configureTestingModule({ providers: [{ provide: AuthService, useValue: { stepUp } }] });
    const fixture = TestBed.createComponent(StepUpPrompt);
    fixture.detectChanges();
    (fixture.nativeElement as HTMLElement).querySelector('button')!.click();
    expect(stepUp).toHaveBeenCalled();
  });

  it('only takes a return path inside this app, once', () => {
    TestBed.configureTestingModule({
      providers: [{ provide: OAuthService, useValue: { configure: () => {}, setupAutomaticSilentRefresh: () => {}, events: { subscribe: () => {} } } }, { provide: HttpClient, useValue: {} }],
    });
    const auth = TestBed.inject(AuthService);
    sessionStorage.setItem('collectb.afterStepUp', '/catalog?tab=review');
    expect(auth.takeReturnUrl()).toBe('/catalog?tab=review');
    expect(auth.takeReturnUrl()).toBeNull();
    for (const bad of ['//evil.example', 'https://evil.example', '/callback']) {
      sessionStorage.setItem('collectb.afterStepUp', bad);
      expect(auth.takeReturnUrl()).toBeNull();
    }
  });
});
