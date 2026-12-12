# Prism Console (Angular)

One app, two roles: **Team portal** (log in with a virtual key) and **Admin console** (log in with the admin token).

```bash
npm ci
npm start            # http://localhost:4200, proxies /api/* to the gateway on :8080
npm run build        # production build -> dist/frontend/browser
PRISM_API_URL=https://<gateway-host> npm run build:prod   # production build with the gateway URL injected (Netlify)
```

- API calls: `src/app/core/api/*` (typed models in `core/models.ts`, mirroring `docs/API.md`).
- Auth: `core/auth.service.ts` (sessionStorage) + `core/auth.interceptor.ts` (Bearer for team, `X-Admin-Token` for admin).
- Playground streaming: `shared/playground/chat-client.ts` (native `fetch` + SSE parser).
- Deploy: `netlify.toml` (base `frontend`, publish `dist/frontend/browser`, SPA redirect).
