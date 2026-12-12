import { ChangeDetectionStrategy, Component, inject } from '@angular/core';
import { TeamApiService } from '../../core/api/team-api.service';
import { LogFeedComponent, LogFetcher } from '../../shared/log-feed.component';

@Component({
  selector: 'p-team-activity',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [LogFeedComponent],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Activity</h1>
          <p>Your team's recent requests, newest first. Click a row for routing, cache and failover details.</p>
        </div>
      </div>
      <p-log-feed [fetcher]="fetcher" title="Recent requests" />
    </div>
  `,
})
export class TeamActivityComponent {
  private readonly api = inject(TeamApiService);
  readonly fetcher: LogFetcher = (before, limit) => this.api.logs({ before, limit });
}
