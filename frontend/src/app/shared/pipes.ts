import { Pipe, PipeTransform } from '@angular/core';
import { formatInt, formatMs, formatPercent, formatUsd, localTime, relativeTime } from './format';

@Pipe({ name: 'usd' })
export class UsdPipe implements PipeTransform {
  transform(value: number | null | undefined, significant = 6): string {
    return formatUsd(value, significant);
  }
}

@Pipe({ name: 'pct' })
export class PercentPipe implements PipeTransform {
  transform(value: number | null | undefined, digits = 1): string {
    return formatPercent(value, digits);
  }
}

@Pipe({ name: 'int' })
export class IntPipe implements PipeTransform {
  transform(value: number | null | undefined): string {
    return formatInt(value);
  }
}

@Pipe({ name: 'ms' })
export class MsPipe implements PipeTransform {
  transform(value: number | null | undefined): string {
    return formatMs(value);
  }
}

/** Impure so "12s ago" stays current whenever the view re-renders. */
@Pipe({ name: 'ago', pure: false })
export class AgoPipe implements PipeTransform {
  transform(value: string | Date | null | undefined): string {
    return relativeTime(value);
  }
}

@Pipe({ name: 'localTime' })
export class LocalTimePipe implements PipeTransform {
  transform(value: string | null | undefined, withDate = true): string {
    return localTime(value, withDate);
  }
}

export const FORMAT_PIPES = [UsdPipe, PercentPipe, IntPipe, MsPipe, AgoPipe, LocalTimePipe] as const;
