import { ChangeDetectionStrategy, Component, booleanAttribute, input } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { MatTooltipModule } from '@angular/material/tooltip';

@Component({
  selector: 'p-kpi-tile',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, MatTooltipModule],
  template: `
    <div class="kpi" [class.accent]="accent()" [matTooltip]="hint() ?? ''">
      <div class="head">
        @if (icon()) { <mat-icon>{{ icon() }}</mat-icon> }
        <span>{{ label() }}</span>
      </div>
      @if (loading()) {
        <div class="skeleton value-skel"></div>
      } @else {
        <div class="value" [class.mono]="mono()" [style.color]="tone() ? 'var(--p-' + tone() + ')' : null">{{ value() }}</div>
      }
      @if (sub()) { <div class="sub">{{ sub() }}</div> }
    </div>
  `,
  styles: `
    .kpi {
      background: var(--p-surface); border: 1px solid var(--p-border); border-radius: var(--p-radius);
      padding: 16px 18px; display: flex; flex-direction: column; gap: 6px; min-height: 104px; position: relative; overflow: hidden;
    }
    .kpi.accent::before { content: ''; position: absolute; inset: 0 0 auto 0; height: 2px; background: var(--p-gradient); }
    .head { display: flex; align-items: center; gap: 6px; color: var(--p-muted); font-size: 12.5px; font-weight: 500; }
    .head mat-icon { font-size: 17px; width: 17px; height: 17px; }
    .value { font-size: 26px; font-weight: 600; letter-spacing: -0.02em; line-height: 1.2; word-break: break-all; }
    .value.mono { font-family: var(--p-mono); font-size: 22px; }
    .value-skel { height: 30px; width: 60%; }
    .sub { font-size: 12px; color: var(--p-muted); }
  `,
})
export class KpiTileComponent {
  readonly label = input.required<string>();
  readonly value = input<string | number | null>('—');
  readonly sub = input<string | null>(null);
  readonly icon = input<string | null>(null);
  readonly hint = input<string | null>(null);
  readonly loading = input(false, { transform: booleanAttribute });
  readonly mono = input(false, { transform: booleanAttribute });
  readonly accent = input(false, { transform: booleanAttribute });
  readonly tone = input<'green' | 'amber' | 'red' | 'blue' | null>(null);
}
