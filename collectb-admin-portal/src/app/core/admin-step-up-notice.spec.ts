import { TestBed } from '@angular/core/testing';
import { of } from 'rxjs';
import { AdminStepUpNotice } from './admin-step-up-notice';
import { AuthService } from './auth.service';
import { CurrentUserService } from './current-user.service';

describe('AdminStepUpNotice', () => {
  function render(catalogMfaRequired: boolean, recent: boolean): string {
    TestBed.resetTestingModule();
    TestBed.configureTestingModule({
      providers: [
        { provide: AuthService, useValue: { stepUp: () => {} } },
        {
          provide: CurrentUserService,
          useValue: { me: () => ({ catalogMfaRequired }), hasRecentStepUp: () => recent, ensureLoaded: () => of(null) },
        },
      ],
    });
    const fixture = TestBed.createComponent(AdminStepUpNotice);
    fixture.detectChanges();
    return fixture.nativeElement.textContent;
  }

  it('asks for the second factor only when it is required and missing', () => {
    expect(render(true, false)).toContain('authenticator app');
    expect(render(true, true)).not.toContain('authenticator app');
    expect(render(false, false)).not.toContain('authenticator app');
  });
});
