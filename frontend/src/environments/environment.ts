/**
 * Development: API calls go to /api/* on the dev server, which proxies them to the gateway on :8080 and strips
 * the /api prefix (proxy.conf.json). A separate prefix keeps Angular routes like /admin/keys from colliding
 * with the gateway's /admin/* API on page reload.
 */
export const environment = {
  production: false,
  apiBaseUrl: '/api',
};
