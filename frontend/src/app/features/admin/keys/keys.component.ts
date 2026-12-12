import { ChangeDetectionStrategy, Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatMenuModule } from '@angular/material/menu';
import { MatTooltipModule } from '@angular/material/tooltip';
import { Observable, filter, switchMap } from 'rxjs';
import { AdminApiService } from '../../../core/api/admin-api.service';
import { KeyView, KeyWithSecret } from '../../../core/models';
import { NotifyService, errorMessage } from '../../../core/notify.service';
import { BudgetBarComponent } from '../../../shared/budget-bar.component';
import { confirmDialog } from '../../../shared/confirm-dialog.component';
import { EmptyStateComponent } from '../../../shared/empty-state.component';
import { AgoPipe, LocalTimePipe } from '../../../shared/pipes';
import { KeyFormDialogComponent, KeyFormData, KeyFormResult } from './key-form-dialog.component';
import { SecretKeyDialogComponent, SecretKeyData } from './secret-key-dialog.component';

@Component({
  selector: 'p-admin-keys',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatIconModule, MatMenuModule, MatTooltipModule, BudgetBarComponent, EmptyStateComponent, AgoPipe, LocalTimePipe],
  template: `
    <div class="page">
      <div class="page-header">
        <div>
          <h1>Teams &amp; keys</h1>
          <p>Each team has one virtual key, used by its app and for the team portal. Changes take effect within ~30 s.</p>
        </div>
        <div class="row">
          <button mat-icon-button matTooltip="Refresh" (click)="load()"><mat-icon>refresh</mat-icon></button>
          <button mat-flat-button class="btn-prism" (click)="create()"><mat-icon>add</mat-icon> Create team</button>
        </div>
      </div>

      @if (error()) { <div class="error-banner"><mat-icon>error</mat-icon><span>{{ error() }}</span></div> }

      <div class="card flush">
        @if (keys(); as list) {
          @if (list.length) {
            <div class="table-wrap">
              <table class="p-table">
                <thead><tr>
                  <th>Team</th><th>Key</th><th>Status</th><th>Spend vs budget</th><th class="right">RPM</th><th>Models</th><th>Cache</th><th>Created</th><th></th>
                </tr></thead>
                <tbody>
                  @for (k of list; track k.id) {
                    <tr [class.disabled]="k.status !== 'active'">
                      <td>
                        <div class="team">{{ k.team }}</div>
                        @if (k.description) { <div class="small muted">{{ k.description }}</div> }
                      </td>
                      <td class="mono small nowrap">{{ k.key_hint }}</td>
                      <td><span class="chip" [class.green]="k.status === 'active'" [class.red]="k.status !== 'active'">{{ k.status }}</span></td>
                      <td class="bar"><p-budget-bar [spend]="k.month_spend_usd" [budget]="k.monthly_budget_usd" compact /></td>
                      <td class="right mono">{{ k.rpm_limit }}</td>
                      <td><div class="row wrap gap4">@for (m of k.model_allowlist; track m) { <span class="chip violet mono">{{ m }}</span> }</div></td>
                      <td>
                        @if (k.cache_enabled) { <span class="chip blue mono">on · {{ k.cache_threshold }}</span> } @else { <span class="chip">off</span> }
                      </td>
                      <td class="nowrap small" [title]="k.created_at | localTime">
                        {{ k.created_at | ago }}
                        @if (k.rotated_at) { <div class="muted">rotated {{ k.rotated_at | ago }}</div> }
                      </td>
                      <td class="right">
                        <button mat-icon-button [matMenuTriggerFor]="menu" [disabled]="busyId() === k.id" aria-label="Actions"><mat-icon>more_vert</mat-icon></button>
                        <mat-menu #menu="matMenu" xPosition="before">
                          <button mat-menu-item (click)="edit(k)"><mat-icon>edit</mat-icon> Edit limits</button>
                          <button mat-menu-item (click)="rotate(k)"><mat-icon>autorenew</mat-icon> Rotate key</button>
                          <button mat-menu-item (click)="resetUsage(k)"><mat-icon>restart_alt</mat-icon> Reset budget usage</button>
                          @if (k.status === 'active') {
                            <button mat-menu-item (click)="disable(k)"><mat-icon class="red">block</mat-icon> Disable</button>
                          } @else {
                            <button mat-menu-item (click)="enable(k)"><mat-icon class="green">check_circle</mat-icon> Enable</button>
                          }
                        </mat-menu>
                      </td>
                    </tr>
                  }
                </tbody>
              </table>
            </div>
          } @else {
            <p-empty icon="key" title="No teams yet" text="Create the first team to issue a virtual key." />
          }
        } @else if (!error()) {
          <div class="stack" style="padding: 16px 20px">@for (i of [1, 2, 3, 4]; track i) { <div class="skeleton" style="height: 34px"></div> }</div>
        }
      </div>
    </div>
  `,
  styles: `
    .team { font-weight: 600; }
    .bar { min-width: 190px; }
    .gap4 { gap: 4px; }
    tr.disabled td { opacity: 0.6; }
    mat-icon.red { color: var(--p-red); }
    mat-icon.green { color: var(--p-green); }
  `,
})
export class AdminKeysComponent {
  private readonly api = inject(AdminApiService);
  private readonly dialog = inject(MatDialog);
  private readonly notify = inject(NotifyService);

  readonly keys = signal<KeyView[] | null>(null);
  readonly error = signal<string | null>(null);
  readonly busyId = signal<string | null>(null);

  constructor() {
    this.load();
  }

  load(): void {
    this.api.keys().subscribe({
      next: (r) => {
        this.keys.set([...r.items].sort((a, b) => a.team.localeCompare(b.team)));
        this.error.set(null);
      },
      error: (e) => this.error.set(`Could not load keys: ${errorMessage(e)}`),
    });
  }

  create(): void {
    this.openForm({}).subscribe((r) => {
      if (r?.kind !== 'created') return;
      this.notify.ok(`Team ${r.value.key.team} created.`);
      this.showSecret(r.value, 'created');
      this.load();
    });
  }

  edit(k: KeyView): void {
    this.openForm({ key: k }).subscribe((r) => {
      if (r?.kind !== 'updated') return;
      this.notify.ok(`Saved ${r.value.team}. Changes apply within ~30 s.`);
      this.load();
    });
  }

  rotate(k: KeyView): void {
    this.confirmThen(
      {
        title: `Rotate key for "${k.team}"?`,
        message: `The current key (${k.key_hint}) stops working immediately for the team's app and portal. A new key will be shown once.`,
        confirmText: 'Rotate key',
        danger: true,
        icon: 'autorenew',
      },
      k,
      () => this.api.rotateKey(k.id),
      (r) => {
        this.notify.ok(`Key for ${k.team} rotated.`);
        this.showSecret(r, 'rotated');
      },
    );
  }

  resetUsage(k: KeyView): void {
    this.confirmThen(
      {
        title: `Reset budget usage for "${k.team}"?`,
        message: `This month's spend counter goes back to $0 (request logs are kept). The team can spend its full monthly budget again.`,
        confirmText: 'Reset usage',
        icon: 'restart_alt',
      },
      k,
      () => this.api.resetUsage(k.id),
      () => this.notify.ok(`Budget usage for ${k.team} reset.`),
    );
  }

  disable(k: KeyView): void {
    this.confirmThen(
      {
        title: `Disable "${k.team}"?`,
        message: 'API calls and portal sign-in with this key will return 401 until it is enabled again.',
        confirmText: 'Disable',
        danger: true,
        icon: 'block',
      },
      k,
      () => this.api.disableKey(k.id),
      () => this.notify.ok(`${k.team} disabled.`),
    );
  }

  enable(k: KeyView): void {
    this.busyId.set(k.id);
    this.api.enableKey(k.id).subscribe({
      next: () => {
        this.busyId.set(null);
        this.notify.ok(`${k.team} enabled.`);
        this.load();
      },
      error: (e) => {
        this.busyId.set(null);
        this.notify.apiError('Enable failed', e);
      },
    });
  }

  private confirmThen<T>(
    data: Parameters<typeof confirmDialog>[1],
    k: KeyView,
    action: () => Observable<T>,
    done: (r: T) => void,
  ): void {
    confirmDialog(this.dialog, data)
      .pipe(
        filter(Boolean),
        switchMap(() => {
          this.busyId.set(k.id);
          return action();
        }),
      )
      .subscribe({
        next: (r) => {
          this.busyId.set(null);
          done(r);
          this.load();
        },
        error: (e) => {
          this.busyId.set(null);
          this.notify.apiError(`${data.confirmText ?? 'Action'} failed`, e);
        },
      });
  }

  private openForm(data: KeyFormData): Observable<KeyFormResult | undefined> {
    return this.dialog
      .open<KeyFormDialogComponent, KeyFormData, KeyFormResult>(KeyFormDialogComponent, { data, width: '600px', maxWidth: '96vw', autoFocus: 'first-tabbable' })
      .afterClosed();
  }

  private showSecret(result: KeyWithSecret, action: 'created' | 'rotated'): void {
    this.dialog.open<SecretKeyDialogComponent, SecretKeyData>(SecretKeyDialogComponent, {
      data: { result, action },
      width: '560px',
      maxWidth: '96vw',
      disableClose: true,
    });
  }
}
