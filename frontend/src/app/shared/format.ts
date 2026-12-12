/** Formatting helpers shared by pipes and components. Never produce scientific notation. */

export function formatUsd(value: number | null | undefined, significant = 6): string {
  if (value === null || value === undefined || Number.isNaN(value)) return '—';
  if (value === 0) return '$0.00';
  const abs = Math.abs(value);
  const sign = value < 0 ? '-' : '';
  if (abs >= 1) {
    return sign + '$' + abs.toLocaleString('en-US', { minimumFractionDigits: 2, maximumFractionDigits: 2 });
  }
  if (abs >= 0.01) {
    return sign + '$' + trimZeros(abs.toFixed(4), 2);
  }
  // small values: keep `significant` significant digits, capped at 12 decimals
  const decimals = Math.min(12, -Math.floor(Math.log10(abs)) + (significant - 1));
  return sign + '$' + trimZeros(abs.toFixed(decimals), 2);
}

/** Strip trailing zeros but keep at least `minDecimals` decimals. */
function trimZeros(s: string, minDecimals: number): string {
  if (!s.includes('.')) return s;
  let [int, frac] = s.split('.');
  frac = frac.replace(/0+$/, '');
  while (frac.length < minDecimals) frac += '0';
  return `${int}.${frac}`;
}

export function formatPercent(ratio: number | null | undefined, digits = 1): string {
  if (ratio === null || ratio === undefined || Number.isNaN(ratio)) return '—';
  return `${(ratio * 100).toFixed(digits)}%`;
}

export function formatInt(n: number | null | undefined): string {
  if (n === null || n === undefined || Number.isNaN(n)) return '—';
  return Math.round(n).toLocaleString('en-US');
}

export function formatMs(n: number | null | undefined): string {
  if (n === null || n === undefined || Number.isNaN(n)) return '—';
  return `${Math.round(n).toLocaleString('en-US')} ms`;
}

export function relativeTime(iso: string | Date | null | undefined, now: number = Date.now()): string {
  if (!iso) return '—';
  const t = typeof iso === 'string' ? Date.parse(iso) : iso.getTime();
  if (Number.isNaN(t)) return '—';
  const s = Math.round((now - t) / 1000);
  const fut = s < 0;
  const a = Math.abs(s);
  let out: string;
  if (a < 5) return 'just now';
  if (a < 60) out = `${a}s`;
  else if (a < 3600) out = `${Math.floor(a / 60)}m`;
  else if (a < 86400) out = `${Math.floor(a / 3600)}h`;
  else out = `${Math.floor(a / 86400)}d`;
  return fut ? `in ${out}` : `${out} ago`;
}

export function localTime(iso: string | null | undefined, withDate = true): string {
  if (!iso) return '—';
  const d = new Date(iso);
  if (Number.isNaN(d.getTime())) return '—';
  return withDate
    ? d.toLocaleString(undefined, { month: 'short', day: 'numeric', hour: '2-digit', minute: '2-digit', second: '2-digit' })
    : d.toLocaleTimeString(undefined, { hour: '2-digit', minute: '2-digit', second: '2-digit' });
}
