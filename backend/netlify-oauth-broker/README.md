# Voice Trainer OAuth Broker (Netlify Functions)

Serverless HTTPS token-exchange proxy so end users of **Voice Trainer** can sign in with Google without creating their own Google Cloud OAuth Client ID or Client Secret.

`GOOGLE_CLIENT_SECRET` lives **only** in Netlify environment variables (scope: **Functions**) — never inside the Android APK or Git.

## Endpoints
- `GET /health` → `{ "ok": true }`
- `GET /oauth/config` → `{ "client_id": "...", "scopes": [...] }` (never returns `client_secret`)
- `POST /oauth/exchange` → accepts `{ "code", "redirect_uri", "code_verifier" }`, validates `http://127.0.0.1:<port>/callback`, injects `GOOGLE_CLIENT_SECRET`, returns `{ "access_token", "refresh_token", "expires_in", "email" }`
- `POST /oauth/refresh` → accepts `{ "refresh_token" }`, injects `GOOGLE_CLIENT_SECRET`, returns `{ "access_token", "expires_in" }`

## Deploy Steps
1. Create a new Netlify site pointing to `backend/netlify-oauth-broker/` (or deploy that folder via Netlify CLI / MCP).
2. In **Netlify Dashboard → Site configuration → Environment variables** (scope: **Functions**), add:
   - `GOOGLE_CLIENT_ID` = your GCP Desktop OAuth Client ID
   - `GOOGLE_CLIENT_SECRET` = your GCP Desktop OAuth Client Secret
   - *(Optional)* `ALLOWED_SCOPES` = space-separated scopes (defaults to `openid userinfo.email userinfo.profile colaboratory`)
   - *(Optional)* `RATE_LIMIT_PER_MIN` = per-IP request limit (default: `20`)
3. Trigger a redeploy so the new env vars are baked into the Functions runtime.
4. Paste the resulting HTTPS site URL (e.g. `https://your-site.netlify.app`) into **Voice Trainer → Train → Server** and tap **Sign in with Google**.

## Google OAuth Consent Screen Note
- **Testing mode:** Up to **100** manually added test users; refresh tokens expire after **7 days**.
- **Production (Public):** Anyone can sign in, but sensitive/restricted scopes (`colaboratory`, `cloud-platform`) require Google OAuth app verification.

## Local Test
```bash
node --test test/broker.test.mjs
```
