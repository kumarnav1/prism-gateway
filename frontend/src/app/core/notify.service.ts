import { HttpErrorResponse } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { MatSnackBar } from '@angular/material/snack-bar';
import { ApiErrorBody } from './models';

@Injectable({ providedIn: 'root' })
export class NotifyService {
  private readonly snack = inject(MatSnackBar);

  ok(message: string): void {
    this.snack.open(message, 'OK', { duration: 3500, panelClass: 'snack-ok' });
  }

  error(message: string): void {
    this.snack.open(message, 'Dismiss', { duration: 6000, panelClass: 'snack-error' });
  }

  apiError(prefix: string, err: unknown): void {
    this.error(`${prefix}: ${errorMessage(err)}`);
  }
}

/** Human-readable message from an HttpErrorResponse carrying the OpenAI error shape. */
export function errorMessage(err: unknown): string {
  if (err instanceof HttpErrorResponse) {
    if (err.status === 0) return 'gateway unreachable';
    const body = err.error as Partial<ApiErrorBody> | null;
    if (body?.error?.message) return `${body.error.message} (${body.error.type}, HTTP ${err.status})`;
    return `HTTP ${err.status} ${err.statusText || ''}`.trim();
  }
  return err instanceof Error ? err.message : 'unknown error';
}
