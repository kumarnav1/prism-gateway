import { environment } from '../../environments/environment';

/** Base URL of the Prism backend ('' in dev so the dev-server proxy is used). */
export const API_BASE_URL: string = environment.apiBaseUrl.replace(/\/+$/, '');

export function apiUrl(path: string): string {
  return `${API_BASE_URL}${path}`;
}

/** Path part of a URL produced by apiUrl(), used by the interceptor to decide which header to add. */
export function apiPath(url: string): string | null {
  if (API_BASE_URL && url.startsWith(API_BASE_URL)) return url.slice(API_BASE_URL.length) || '/';
  if (url.startsWith('/')) return url;
  return null;
}
