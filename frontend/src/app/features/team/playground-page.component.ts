import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { AuthService } from '../../core/auth.service';
import { PlaygroundComponent } from '../../shared/playground/playground.component';

@Component({
  selector: 'p-team-playground',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [PlaygroundComponent],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Playground</h1>
          <p>Calls <span class="mono">POST /v1/chat/completions</span> with your team key, exactly like your application would.</p>
        </div>
      </div>
      <p-playground [apiKey]="auth.credential() ?? ''" />
    </div>
  `,
})
export class TeamPlaygroundComponent {
  readonly auth = inject(AuthService);
}
