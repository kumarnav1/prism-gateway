import { ChangeDetectionStrategy, Component, computed, inject, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatSelectModule } from '@angular/material/select';
import { AdminApiService } from '../../core/api/admin-api.service';
import { KeyView, LOG_STATUSES, LogStatus } from '../../core/models';
import { LogFeedComponent, LogFetcher } from '../../shared/log-feed.component';
import { statusColor } from '../../shared/status-chip.component';

@Component({
  selector: 'p-admin-requests',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [FormsModule, MatFormFieldModule, MatSelectModule, MatButtonModule, MatIconModule, LogFeedComponent],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Requests</h1>
          <p>Every request across all teams, newest first. Click a row for route reason, cache and attempts.</p>
        </div>
        <div class="row wrap filters">
          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>Team</mat-label>
            <mat-select [ngModel]="team()" (ngModelChange)="team.set($event)">
              <mat-option [value]="null">All teams</mat-option>
              @for (k of keys(); track k.id) { <mat-option [value]="k.team">{{ k.team }}</mat-option> }
            </mat-select>
          </mat-form-field>
          <mat-form-field appearance="outline" subscriptSizing="dynamic">
            <mat-label>Status</mat-label>
            <mat-select [ngModel]="status()" (ngModelChange)="status.set($event)">
              <mat-option [value]="null">Any status</mat-option>
              @for (s of statuses; track s) { <mat-option [value]="s"><span class="dot {{ color(s) }}" style="margin-right: 8px"></span>{{ s }}</mat-option> }
            </mat-select>
          </mat-form-field>
          @if (team() || status()) { <button mat-button (click)="team.set(null); status.set(null)"><mat-icon>filter_alt_off</mat-icon> Clear</button> }
        </div>
      </div>
      <p-log-feed [fetcher]="fetcher()" [showTeam]="true" title="Recent requests" />
    </div>
  `,
  styles: `.filters mat-form-field { width: 200px; }`,
})
export class AdminRequestsComponent {
  private readonly api = inject(AdminApiService);
  readonly statuses = LOG_STATUSES;
  readonly color = statusColor;
  readonly keys = signal<KeyView[]>([]);
  readonly team = signal<string | null>(null);
  readonly status = signal<LogStatus | null>(null);

  /** New fetcher whenever a filter changes, which resets the feed. */
  readonly fetcher = computed<LogFetcher>(() => {
    const key = this.team();
    const status = this.status();
    return (before, limit) => this.api.logs({ key, status, before, limit });
  });

  constructor() {
    this.api.keys().subscribe({ next: (r) => this.keys.set([...r.items].sort((a, b) => a.team.localeCompare(b.team))) });
  }
}
