import { ChangeDetectionStrategy, Component, input, output } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';
import { LogEntry } from '../core/models';
import { AgoPipe, IntPipe, LocalTimePipe, MsPipe, UsdPipe } from './pipes';
import { StatusChipComponent } from './status-chip.component';

@Component({
  selector: 'p-log-table',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, MatTooltipModule, StatusChipComponent, UsdPipe, IntPipe, MsPipe, AgoPipe, LocalTimePipe],
  template: `
    <div class="table-wrap">
      <table class="p-table">
        <thead>
          <tr>
            <th>Time</th>
            @if (showTeam()) { <th>Team</th> }
            <th>Model → served by</th>
            <th>Status</th>
            <th class="right">Tokens in / out</th>
            <th class="right">Cost</th>
            <th>Cache</th>
            <th class="right">Retries</th>
            <th class="right">Latency</th>
          </tr>
        </thead>
        <tbody>
          @for (e of entries(); track e.request_id) {
            <tr class="clickable" [class.selected]="e.request_id === selectedId()" (click)="rowClick.emit(e)">
              <td class="nowrap" [matTooltip]="e.created_at | ago">{{ e.created_at | localTime: false }}</td>
              @if (showTeam()) { <td><span class="chip outline">{{ e.team }}</span></td> }
              <td class="nowrap">
                <span class="mono">{{ e.requested_model }}</span>
                @if (e.route_tier) { <span class="chip violet tier">{{ e.route_tier }}</span> }
                <span class="muted"> → </span>
                <span class="mono">{{ servedBy(e) }}</span>
                @if (e.fallback) { <span class="chip amber fb" matTooltip="Served by a fallback model">fallback</span> }
                @if (e.stream) { <mat-icon class="stream" matTooltip="Streaming">stream</mat-icon> }
              </td>
              <td><p-status-chip [status]="e.status" /></td>
              <td class="right mono nowrap">{{ e.prompt_tokens | int }} / {{ e.completion_tokens | int }}</td>
              <td class="right mono nowrap">{{ e.cost_usd | usd }}</td>
              <td>
                @if (e.cache === 'hit') {
                  <span class="chip blue">hit{{ e.cache_similarity !== null ? ' · ' + e.cache_similarity.toFixed(3) : '' }}</span>
                } @else if (e.cache) {
                  <span class="chip" [matTooltip]="e.cache_bypass_reason ?? ''">{{ e.cache }}{{ e.cache_bypass_reason ? ' · bypass' : '' }}</span>
                } @else {
                  <span class="muted">—</span>
                }
              </td>
              <td class="right mono">{{ e.retries }}</td>
              <td class="right mono nowrap">{{ e.latency_ms | ms }}</td>
            </tr>
          }
        </tbody>
      </table>
    </div>
  `,
  styles: `
    .tier { margin-left: 4px; font-size: 10.5px; padding: 0 6px; }
    .fb { margin-left: 6px; font-size: 10.5px; padding: 0 6px; }
    .stream { font-size: 15px; width: 15px; height: 15px; vertical-align: middle; margin-left: 4px; color: var(--p-muted); }
  `,
})
export class LogTableComponent {
  readonly entries = input.required<LogEntry[]>();
  readonly showTeam = input(false);
  readonly selectedId = input<string | null>(null);
  readonly rowClick = output<LogEntry>();

  servedBy(e: LogEntry): string {
    if (e.status === 'cache_hit' || e.cache === 'hit') return 'cache';
    if (e.resolved_provider && e.resolved_model) return `${e.resolved_provider}/${e.resolved_model}`;
    return e.resolved_model ?? e.resolved_provider ?? '—';
  }
}
