#!/usr/bin/env node
/**
 * Post-build step: replaces the `__PRISM_API_URL__` placeholder (from
 * src/environments/environment.prod.ts) in the built JS bundles with
 * process.env.PRISM_API_URL (fallback http://localhost:8080).
 *
 * Usage: PRISM_API_URL=https://my-api.onrender.com node scripts/set-env.mjs [distDir]
 */
import { readdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { join, resolve, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';

const PLACEHOLDER = '__PRISM_API_URL__';
const here = dirname(fileURLToPath(import.meta.url));
const distDir = resolve(process.argv[2] ?? join(here, '..', 'dist', 'frontend', 'browser'));
// On Netlify (NETLIFY=true) or any CI the URL is mandatory and must be https: a silent localhost fallback
// would produce a site that "deploys fine" but calls the visitor's own machine, and an http API is blocked
// as mixed content on an https site. Locally the localhost fallback is kept for convenience.
const hosted = process.env.NETLIFY === 'true' || process.env.CI === 'true';
const rawUrl = (process.env.PRISM_API_URL || '').trim();
if (hosted && !rawUrl) {
  console.error('[set-env] PRISM_API_URL is not set. In Netlify: Site configuration > Environment variables >');
  console.error('[set-env]   PRISM_API_URL = https://<your-gateway>.onrender.com   (then redeploy)');
  process.exit(1);
}
const apiUrl = (rawUrl || 'http://localhost:8080').replace(/\/+$/, '');

if (!/^https?:\/\/[^\s"'`]+$/.test(apiUrl)) {
  console.error(`[set-env] PRISM_API_URL is not a valid http(s) URL: "${apiUrl}"`);
  process.exit(1);
}
if (hosted && !apiUrl.startsWith('https://')) {
  console.error(`[set-env] PRISM_API_URL must use https on a hosted build (got "${apiUrl}").`);
  process.exit(1);
}

function walk(dir) {
  return readdirSync(dir).flatMap((name) => {
    const p = join(dir, name);
    return statSync(p).isDirectory() ? walk(p) : [p];
  });
}

let files;
try {
  files = walk(distDir).filter((f) => f.endsWith('.js'));
} catch {
  console.error(`[set-env] build output not found at ${distDir}. Run "ng build" first.`);
  process.exit(1);
}

let replaced = 0;
for (const file of files) {
  const src = readFileSync(file, 'utf8');
  if (src.includes(PLACEHOLDER)) {
    writeFileSync(file, src.split(PLACEHOLDER).join(apiUrl));
    replaced++;
    console.log(`[set-env] ${file.slice(distDir.length + 1)} -> ${apiUrl}`);
  }
}

if (replaced === 0) {
  console.warn('[set-env] placeholder not found in any bundle (already replaced?)');
} else {
  console.log(`[set-env] API base URL set to ${apiUrl} in ${replaced} file(s).`);
}
