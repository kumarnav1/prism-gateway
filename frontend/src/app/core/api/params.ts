import { HttpParams } from '@angular/common/http';

/** Builds HttpParams, dropping null / undefined / empty-string values. */
export function params(obj: object): HttpParams {
  let p = new HttpParams();
  for (const [k, v] of Object.entries(obj)) {
    if (v === null || v === undefined || v === '') continue;
    p = p.set(k, String(v));
  }
  return p;
}
