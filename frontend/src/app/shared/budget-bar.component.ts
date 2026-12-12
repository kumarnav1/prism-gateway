import { ChangeDetectionStrategy, Component, booleanAttribute, computed, input } from '@angular/core';
import { formatUsd } from './format';

/** Spend vs budget bar: violet below 80 %, amber at >= 80 %, red at >= 100 %. */
@Component({
  selector: 'p-budget-bar',
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="wrap" [class.compact]="compact()">
      @if (!compact()) {
        <div class="labels">
          <span class="mono">{{ spendText() }} <span class="muted">of {{ budgetText() }}</span></span>
          <span class="pct" [class]="level()">{{ pctText() }}</span>
        </div>
      }
      <div class="track" [attr.title]="spendText() + ' / ' + budgetText() + ' (' + pctText() + ')'">
        <div class="fill" [class]="level()" [style.width.%]="barWidth()"></div>
      </div>
      @if (compact()) {
        <div class="labels small"><span class="mono">{{ spendText() }} / {{ budgetText() }}</span><span class="pct" [class]="level()">{{ pctText() }}</span></div>
      }
    </div>
  `,
  styles: `
    .wrap { display: flex; flex-direction: column; gap: 8px; min-width: 140px; }
    .wrap.compact { gap: 4px; }
    .labels { display: flex; justify-content: space-between; align-items: baseline; gap: 8px; font-size: 13px; }
    .labels.small { font-size: 11.5px; }
    .track { height: 8px; border-radius: 999px; background: var(--p-surface-2); border: 1px solid var(--p-border); overflow: hidden; }
    .compact .track { height: 6px; }
    .fill { height: 100%; border-radius: 999px; background: var(--p-gradient); transition: width 0.4s ease; }
    .fill.warn { background: var(--p-amber); }
    .fill.over { background: var(--p-red); }
    .pct { font-weight: 600; font-variant-numeric: tabular-nums; }
    .pct.warn { color: var(--p-amber); }
    .pct.over { color: var(--p-red); }
  `,
})
export class BudgetBarComponent {
  readonly spend = input.required<number>();
  readonly budget = input.required<number>();
  readonly compact = input(false, { transform: booleanAttribute });

  readonly ratio = computed(() => {
    const b = this.budget();
    const s = this.spend();
    if (b <= 0) return s > 0 ? 1 : 0;
    return s / b;
  });
  readonly level = computed(() => (this.ratio() >= 1 ? 'over' : this.ratio() >= 0.8 ? 'warn' : 'ok'));
  readonly barWidth = computed(() => Math.min(100, Math.max(this.ratio() > 0 ? 1 : 0, this.ratio() * 100)));
  readonly pctText = computed(() => {
    const r = this.ratio() * 100;
    return r > 0 && r < 0.1 ? '<0.1%' : `${r.toFixed(r >= 10 ? 0 : 1)}%`;
  });
  readonly spendText = computed(() => formatUsd(this.spend()));
  readonly budgetText = computed(() => formatUsd(this.budget()));
}
