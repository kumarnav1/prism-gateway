import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { TeamApiService } from '../../core/api/team-api.service';
import { AliasView } from '../../core/models';
import { errorMessage } from '../../core/notify.service';
import { AliasCardComponent } from '../../shared/alias-card.component';
import { EmptyStateComponent } from '../../shared/empty-state.component';

@Component({
  selector: 'p-team-models',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, AliasCardComponent, EmptyStateComponent],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Models</h1>
          <p>Aliases your key may call. Prism tries the primary first and fails over down the chain; prices are USD per 1M tokens.</p>
        </div>
      </div>
      @if (error()) { <div class="error-banner"><mat-icon>error</mat-icon><span>{{ error() }}</span></div> }
      @if (items(); as list) {
        @if (list.length) {
          <div class="grid-3">@for (a of list; track a.alias) { <p-alias-card [alias]="a" /> }</div>
        } @else {
          <div class="card"><p-empty icon="hub" title="No models available" text="Your allowlist is empty. Contact your platform admin." /></div>
        }
      } @else if (!error()) {
        <div class="grid-3">@for (i of [1, 2, 3]; track i) { <div class="card"><div class="skeleton" style="height: 160px"></div></div> }</div>
      }
    </div>
  `,
})
export class TeamModelsComponent {
  readonly items = signal<AliasView[] | null>(null);
  readonly error = signal<string | null>(null);

  constructor() {
    inject(TeamApiService).models().subscribe({
      next: (r) => this.items.set(r.items),
      error: (e) => this.error.set(`Could not load models: ${errorMessage(e)}`),
    });
  }
}
