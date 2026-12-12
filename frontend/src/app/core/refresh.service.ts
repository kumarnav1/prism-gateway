import { DestroyRef, Injectable, computed, inject, signal } from '@angular/core';

const KEY = 'prism-auto-refresh';

/** Global auto-refresh switch (top bar) plus a count of pages currently polling. */
@Injectable({ providedIn: 'root' })
export class RefreshService {
  readonly enabled = signal<boolean>(localStorage.getItem(KEY) !== 'off');
  private readonly pollers = signal<number[]>([]);
  readonly active = computed(() => this.pollers().length > 0);
  /** Fastest active polling interval, for the top-bar indicator. */
  readonly intervalMs = computed(() => (this.pollers().length ? Math.min(...this.pollers()) : null));
  readonly lastTick = signal<Date | null>(null);

  setEnabled(on: boolean): void {
    this.enabled.set(on);
    localStorage.setItem(KEY, on ? 'on' : 'off');
  }

  toggle(): void {
    this.setEnabled(!this.enabled());
  }

  register(ms: number): () => void {
    this.pollers.update((p) => [...p, ms]);
    return () =>
      this.pollers.update((p) => {
        const i = p.indexOf(ms);
        return i < 0 ? p : [...p.slice(0, i), ...p.slice(i + 1)];
      });
  }
}

/**
 * Calls `fn` every `ms` while the global auto-refresh switch is on and the tab is visible.
 * Must be called in an injection context (e.g. a component constructor / field initializer).
 */
export function autoRefresh(fn: () => void, ms: number): void {
  const refresh = inject(RefreshService);
  const unregister = refresh.register(ms);
  const id = setInterval(() => {
    if (!refresh.enabled() || document.hidden) return;
    refresh.lastTick.set(new Date());
    fn();
  }, ms);
  inject(DestroyRef).onDestroy(() => {
    clearInterval(id);
    unregister();
  });
}
