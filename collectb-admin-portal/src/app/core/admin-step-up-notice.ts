import { Component, inject, OnInit } from '@angular/core';
import { CurrentUserService } from './current-user.service';
import { StepUpPrompt } from './step-up-prompt';

/**
 * On the pages that change roles, permissions, accounts or brand licences (M-04): shows the step-up prompt while the
 * session has no recent second factor, since the API refuses those changes without one.
 */
@Component({
  selector: 'app-admin-step-up-notice',
  imports: [StepUpPrompt],
  template: `
    @if (needed()) {
      <app-step-up-prompt>Changes on this page need a recent check with your authenticator app.</app-step-up-prompt>
    }
  `,
})
export class AdminStepUpNotice implements OnInit {
  private readonly currentUser = inject(CurrentUserService);

  ngOnInit(): void {
    this.currentUser.ensureLoaded().subscribe();
  }

  protected needed(): boolean {
    const me = this.currentUser.me();
    return !!me && me.catalogMfaRequired !== false && !this.currentUser.hasRecentStepUp();
  }
}
