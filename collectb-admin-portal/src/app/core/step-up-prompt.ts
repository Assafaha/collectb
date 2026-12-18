import { Component, inject } from '@angular/core';
import { ButtonModule } from 'primeng/button';
import { MessageModule } from 'primeng/message';
import { AuthService } from './auth.service';

/**
 * Shown where review, publish and retire are hidden for want of a recent second factor (D-09, M-03). The button sends
 * the user through the sign-in with acr_values=mfa, where the authenticator code is asked for, and back to this page
 * with a token that carries the factor, so the buttons appear.
 */
@Component({
  selector: 'app-step-up-prompt',
  imports: [ButtonModule, MessageModule],
  template: `
    <p-message severity="warn">
      <span class="step-up-text"><ng-content /></span>
      <p-button label="Confirm with authenticator" icon="pi pi-shield" size="small" (onClick)="auth.stepUp()" />
    </p-message>
  `,
  styles: [`.step-up-text { margin-right: 0.75rem; }`],
})
export class StepUpPrompt {
  protected readonly auth = inject(AuthService);
}
