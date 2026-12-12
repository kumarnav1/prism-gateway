import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';
import { LogStatus } from '../core/models';

export function statusColor(status: string): 'green' | 'blue' | 'amber' | 'red' | 'grey' {
  if (status === 'ok') return 'green';
  if (status === 'cache_hit') return 'blue';
  if (status.startsWith('rejected_')) return 'amber';
  if (status === 'upstream_error' || status === 'stream_error') return 'red';
  return 'grey';
}

@Component({
  selector: 'p-status-chip',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `<span class="chip {{ color() }}" [title]="status()"><span class="dot {{ color() }}"></span>{{ label() }}</span>`,
  styles: `.dot { width: 6px; height: 6px; box-shadow: none !important; }`,
})
export class StatusChipComponent {
  readonly status = input.required<LogStatus | string>();
  readonly color = computed(() => statusColor(this.status()));
  readonly label = computed(() => this.status().replace(/_/g, ' '));
}
