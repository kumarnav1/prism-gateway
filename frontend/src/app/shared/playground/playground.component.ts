import { ChangeDetectionStrategy, Component, OnDestroy, computed, input, signal } from '@angular/core';
import { FormsModule } from '@angular/forms';
import { MatAutocompleteModule } from '@angular/material/autocomplete';
import { MatButtonModule } from '@angular/material/button';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatIconModule } from '@angular/material/icon';
import { MatInputModule } from '@angular/material/input';
import { MatSelectModule } from '@angular/material/select';
import { MatSlideToggleModule } from '@angular/material/slide-toggle';
import { MatTooltipModule } from '@angular/material/tooltip';
import { ApiErrorBody, ChatMessage, ChatUsage, PrismHeaderName } from '../../core/models';
import { formatUsd } from '../format';
import { IntPipe, LocalTimePipe } from '../pipes';
import { SAMPLE_PROMPTS, SamplePrompt } from '../samples';
import { sendChat } from './chat-client';

interface HistoryItem {
  at: string;
  prompt: string;
  model: string;
  stream: boolean;
  status: number | null;
  cache: string | null;
  provider: string | null;
  cost: string | null;
  error: string | null;
  latency_ms: number | null;
}

const HEADER_CHIPS: { name: PrismHeaderName; label: string }[] = [
  { name: 'x-prism-provider', label: 'provider' },
  { name: 'x-prism-cache', label: 'cache' },
  { name: 'x-prism-fallback', label: 'fallback' },
  { name: 'x-prism-cost-usd', label: 'cost' },
  { name: 'x-prism-route', label: 'route' },
  { name: 'x-prism-cache-similarity', label: 'similarity' },
  { name: 'x-prism-cache-origin', label: 'cache origin' },
  { name: 'x-ratelimit-remaining', label: 'ratelimit remaining' },
  { name: 'x-ratelimit-limit', label: 'ratelimit limit' },
  { name: 'retry-after', label: 'retry-after' },
  { name: 'x-prism-request-id', label: 'request id' },
];

@Component({
  selector: 'p-playground',
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [
    FormsModule,
    MatFormFieldModule,
    MatInputModule,
    MatSelectModule,
    MatAutocompleteModule,
    MatSlideToggleModule,
    MatButtonModule,
    MatIconModule,
    MatTooltipModule,
    IntPipe,
    LocalTimePipe,
  ],
  templateUrl: './playground.component.html',
  styleUrl: './playground.component.scss',
})
export class PlaygroundComponent implements OnDestroy {
  /** Virtual key used for the call (`Authorization: Bearer <key>`). */
  readonly apiKey = input.required<string>();

  readonly models = ['fast', 'smart', 'auto', 'real-fast', 'real-smart', 'real-auto'];
  readonly samples = SAMPLE_PROMPTS;
  readonly sampleGroups = [
    { label: 'Sample requests', items: SAMPLE_PROMPTS.filter((s) => s.group === 'sample_requests') },
    { label: 'Routing eval (auto)', items: SAMPLE_PROMPTS.filter((s) => s.group === 'routing_eval') },
  ];
  readonly headerChips = HEADER_CHIPS;

  // form state
  readonly model = signal('fast');
  readonly stream = signal(true);
  readonly systemPrompt = signal('');
  readonly prompt = signal('');
  readonly showSystem = signal(false);
  /** Earlier turns from a multi-turn sample, sent before the user prompt. */
  readonly priorTurns = signal<ChatMessage[]>([]);
  readonly sampleId = signal<string | null>(null);

  // response state
  readonly running = signal(false);
  readonly output = signal('');
  readonly status = signal<number | null>(null);
  readonly headers = signal<Partial<Record<PrismHeaderName, string>>>({});
  readonly usage = signal<ChatUsage | null>(null);
  readonly error = signal<ApiErrorBody['error'] | null>(null);
  readonly latencyMs = signal<number | null>(null);
  readonly ttftMs = signal<number | null>(null);
  readonly wasStream = signal(false);
  readonly history = signal<HistoryItem[]>([]);

  readonly hasResponse = computed(() => this.status() !== null || this.running() || this.error() !== null);
  readonly statusClass = computed(() => {
    const s = this.status();
    if (s === null) return '';
    return s < 300 ? 'green' : s < 500 ? 'amber' : 'red';
  });
  readonly selectedSample = computed<SamplePrompt | null>(() => this.samples.find((s) => s.id === this.sampleId()) ?? null);

  private abort: AbortController | null = null;
  private t0 = 0;

  ngOnDestroy(): void {
    this.abort?.abort();
  }

  applySample(id: string | null): void {
    this.sampleId.set(id);
    const s = this.samples.find((x) => x.id === id);
    if (!s) return;
    this.model.set(s.model);
    this.stream.set(s.stream);
    this.systemPrompt.set(s.system ?? '');
    this.showSystem.set(!!s.system);
    const msgs = s.messages;
    const last = msgs.length ? msgs[msgs.length - 1] : null;
    if (last && last.role === 'user') {
      this.prompt.set(last.content);
      this.priorTurns.set(msgs.slice(0, -1));
    } else {
      this.prompt.set('');
      this.priorTurns.set(msgs);
    }
  }

  clearPriorTurns(): void {
    this.priorTurns.set([]);
  }

  buildMessages(): ChatMessage[] {
    const msgs: ChatMessage[] = [];
    const sys = this.systemPrompt().trim();
    if (sys) msgs.push({ role: 'system', content: sys });
    msgs.push(...this.priorTurns());
    const p = this.prompt();
    if (p.trim()) msgs.push({ role: 'user', content: p });
    return msgs; // may be empty: lets you demo the gateway's 400 invalid_request_error
  }

  onKeydown(ev: KeyboardEvent): void {
    if (ev.key === 'Enter' && (ev.ctrlKey || ev.metaKey)) {
      ev.preventDefault();
      void this.send();
    }
  }

  stop(): void {
    this.abort?.abort();
  }

  async send(): Promise<void> {
    if (this.running()) return;
    const key = this.apiKey().trim();
    if (!key) {
      this.error.set({ message: 'Enter a virtual key first.', type: 'client_error' });
      return;
    }
    const model = this.model().trim() || 'fast';
    const stream = this.stream();
    const messages = this.buildMessages();

    this.output.set('');
    this.status.set(null);
    this.headers.set({});
    this.usage.set(null);
    this.error.set(null);
    this.latencyMs.set(null);
    this.ttftMs.set(null);
    this.wasStream.set(stream);
    this.running.set(true);
    this.abort = new AbortController();
    this.t0 = performance.now();

    try {
      await sendChat(
        key,
        { model, messages, stream },
        {
          onResponse: (status, headers) => {
            this.status.set(status);
            this.headers.set(headers);
          },
          onContent: (text) => {
            if (this.ttftMs() === null) this.ttftMs.set(Math.round(performance.now() - this.t0));
            this.output.update((o) => o + text);
          },
          onUsage: (u) => this.usage.set(u),
          onError: (err) => this.error.set(err),
        },
        this.abort.signal,
      );
    } catch (e) {
      if (e instanceof DOMException && e.name === 'AbortError') {
        this.error.set({ message: 'Request aborted by you (the gateway logs it as client_disconnected).', type: 'aborted' });
      } else {
        this.error.set({
          message: `Network error: ${e instanceof Error ? e.message : String(e)}. Is the gateway reachable (and CORS configured)?`,
          type: 'network_error',
        });
      }
    } finally {
      this.latencyMs.set(Math.round(performance.now() - this.t0));
      this.running.set(false);
      this.abort = null;
      this.pushHistory(model, stream, messages);
    }
  }

  private pushHistory(model: string, stream: boolean, messages: ChatMessage[]): void {
    const h = this.headers();
    const lastUser = [...messages].reverse().find((m) => m.role === 'user');
    const cost = h['x-prism-cost-usd'];
    const item: HistoryItem = {
      at: new Date().toISOString(),
      prompt: lastUser?.content ?? '(empty messages)',
      model,
      stream,
      status: this.status(),
      cache: h['x-prism-cache'] ?? null,
      provider: h['x-prism-provider'] ?? null,
      cost: cost !== undefined ? formatUsd(Number(cost), 8) : stream ? 'n/a (stream)' : null,
      error: this.error()?.type ?? null,
      latency_ms: this.latencyMs(),
    };
    this.history.update((list) => [item, ...list].slice(0, 10));
  }

  reuse(item: HistoryItem): void {
    this.prompt.set(item.prompt === '(empty messages)' ? '' : item.prompt);
    this.model.set(item.model);
    this.stream.set(item.stream);
    this.priorTurns.set([]);
  }

  headerValue(name: PrismHeaderName): string | undefined {
    return this.headers()[name];
  }

  headerTone(name: PrismHeaderName, value: string): string {
    if (name === 'x-prism-cache') return value === 'hit' ? 'blue' : '';
    if (name === 'x-prism-fallback') return value === 'true' ? 'amber' : '';
    if (name === 'x-prism-provider') return value === 'cache' ? 'blue' : value === 'none' ? 'amber' : 'violet';
    if (name === 'x-prism-route') return 'violet';
    return '';
  }

  formatHeader(name: PrismHeaderName, value: string): string {
    if (name === 'x-prism-cost-usd') {
      const n = Number(value);
      return Number.isFinite(n) ? formatUsd(n, 8) : value;
    }
    return value;
  }

  historyTone(item: HistoryItem): string {
    if (item.status === null) return 'red';
    return item.status < 300 ? (item.cache === 'hit' ? 'blue' : 'green') : item.status < 500 ? 'amber' : 'red';
  }
}
