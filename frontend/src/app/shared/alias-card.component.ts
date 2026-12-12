import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { AliasView } from '../core/models';
import { UsdPipe } from './pipes';

@Component({
  selector: 'p-alias-card',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatIconModule, UsdPipe],
  template: `
    @let a = alias();
    <div class="card alias">
      <div class="row head">
        <span class="name mono">{{ a.alias }}</span>
        <span class="chip" [class.violet]="a.kind === 'router'">{{ a.kind }}</span>
      </div>
      @if (a.kind === 'router' && a.router_config; as rc) {
        <p class="muted small">Prism's difficulty router classifies each prompt and forwards it to another alias.</p>
        <div class="router">
          <div class="branch"><span class="muted small">simple prompts →</span> <span class="chip blue mono">{{ rc.simple }}</span></div>
          <div class="branch"><span class="muted small">complex prompts →</span> <span class="chip violet mono">{{ rc.complex }}</span></div>
        </div>
        <p class="muted small">Responses carry <span class="mono">x-prism-route</span> with the chosen tier.</p>
      } @else {
        <ol class="chain">
          @for (t of a.targets; track t.position) {
            <li>
              <div class="row">
                <span class="pos" [class.primary]="t.position === 0">{{ t.position === 0 ? 'primary' : 'fallback ' + t.position }}</span>
                <span class="mono model">{{ t.provider }}/{{ t.model }}</span>
              </div>
              <div class="prices mono small">
                <span><span class="muted">in</span> {{ t.input_per_1m | usd }}</span>
                <span><span class="muted">out</span> {{ t.output_per_1m | usd }}</span>
                <span class="muted">/ 1M tokens</span>
              </div>
            </li>
          }
        </ol>
      }
    </div>
  `,
  styles: `
    .alias { display: flex; flex-direction: column; gap: 12px; height: 100%; }
    .head { justify-content: space-between; }
    .name { font-size: 18px; font-weight: 600; }
    .chain { list-style: none; margin: 0; padding: 0; display: flex; flex-direction: column; gap: 8px; }
    .chain li { border: 1px solid var(--p-border); border-radius: 10px; padding: 10px 12px; position: relative; }
    .chain li + li::before { content: ''; position: absolute; left: 20px; top: -9px; height: 8px; border-left: 1px dashed var(--p-border); }
    .pos { font-size: 11px; text-transform: uppercase; letter-spacing: .05em; color: var(--p-muted); width: 82px; flex: none; }
    .pos.primary { color: var(--p-accent); font-weight: 600; }
    .model { font-size: 13px; }
    .prices { display: flex; gap: 14px; margin-top: 6px; padding-left: 94px; }
    .router { display: flex; flex-direction: column; gap: 8px; }
    .branch { display: flex; align-items: center; gap: 8px; }
    p { margin: 0; }
  `,
})
export class AliasCardComponent {
  readonly alias = input.required<AliasView>();
}
