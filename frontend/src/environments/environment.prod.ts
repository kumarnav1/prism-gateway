/**
 * Production: the placeholder is replaced at build time by scripts/set-env.mjs
 * with the value of the PRISM_API_URL environment variable.
 */
export const environment = {
  production: true,
  apiBaseUrl: '__PRISM_API_URL__',
};
