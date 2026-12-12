import { Injectable, effect, signal } from '@angular/core';

export type ThemeMode = 'dark' | 'light';
const KEY = 'prism-theme';

@Injectable({ providedIn: 'root' })
export class ThemeService {
  readonly mode = signal<ThemeMode>(localStorage.getItem(KEY) === 'light' ? 'light' : 'dark');

  constructor() {
    effect(() => {
      const m = this.mode();
      const root = document.documentElement;
      root.classList.remove('dark', 'light');
      root.classList.add(m);
      localStorage.setItem(KEY, m);
    });
  }

  toggle(): void {
    this.mode.update((m) => (m === 'dark' ? 'light' : 'dark'));
  }
}
