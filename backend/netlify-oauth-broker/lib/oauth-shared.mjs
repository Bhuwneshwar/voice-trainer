export const GOOGLE_TOKEN_ENDPOINT = "https://oauth2.googleapis.com/token";
export const GOOGLE_USERINFO_ENDPOINT = "https://www.googleapis.com/oauth2/v2/userinfo";
export const LOOPBACK_REDIRECT_RE = /^http:\/\/127\.0\.0\.1:\d{2,5}\/callback$/;
export const MAX_BODY_BYTES = 8192;

const DEFAULT_SCOPES = [
  "openid",
  "https://www.googleapis.com/auth/userinfo.email",
  "https://www.googleapis.com/auth/userinfo.profile",
  "https://www.googleapis.com/auth/colaboratory",
];

// Simple in-memory sliding-window rate limiter per warm function instance.
const rateBuckets = new Map();

export function getEnv(name) {
  const netlifyEnv = globalThis.Netlify?.env;
  if (netlifyEnv && typeof netlifyEnv.get === "function") {
    return (netlifyEnv.get(name) ?? "").trim();
  }
  return (globalThis.process?.env?.[name] ?? "").trim();
}

export function getAllowedScopes() {
  const raw = getEnv("ALLOWED_SCOPES");
  if (!raw) return DEFAULT_SCOPES;
  return raw.split(/[\s,]+/).map((s) => s.trim()).filter(Boolean);
}

export function jsonResponse(payload, status = 200) {
  return new Response(JSON.stringify(payload), {
    status,
    headers: {
      "Content-Type": "application/json; charset=utf-8",
      "Cache-Control": "no-store",
      "X-Content-Type-Options": "nosniff",
    },
  });
}

export function checkRateLimit(clientKey) {
  const limitRaw = Number.parseInt(getEnv("RATE_LIMIT_PER_MIN") || "20", 10);
  const limit = Number.isFinite(limitRaw) && limitRaw > 0 ? limitRaw : 20;
  const now = Date.now();
  const windowStart = now - 60_000;
  const key = clientKey || "unknown";
  const recent = (rateBuckets.get(key) ?? []).filter((ts) => ts > windowStart);
  if (recent.length >= limit) {
    rateBuckets.set(key, recent);
    return false;
  }
  recent.push(now);
  rateBuckets.set(key, recent);
  return true;
}

export async function readJsonBody(req) {
  const declaredLen = Number.parseInt(req.headers.get("content-length") || "0", 10);
  if (Number.isFinite(declaredLen) && declaredLen > MAX_BODY_BYTES) {
    return { error: jsonResponse({ error: "Payload too large" }, 413) };
  }
  const text = await req.text();
  if (text.length > MAX_BODY_BYTES) {
    return { error: jsonResponse({ error: "Payload too large" }, 413) };
  }
  if (!text.trim()) {
    return { error: jsonResponse({ error: "Empty JSON body" }, 400) };
  }
  try {
    const parsed = JSON.parse(text);
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
      return { error: jsonResponse({ error: "Expected JSON object" }, 400) };
    }
    return { data: parsed };
  } catch {
    return { error: jsonResponse({ error: "Invalid JSON body" }, 400) };
  }
}

export function sanitizeGoogleError(bodyText) {
  try {
    const parsed = JSON.parse(bodyText);
    const err = typeof parsed.error === "string" ? parsed.error : "oauth_error";
    const desc = typeof parsed.error_description === "string" ? parsed.error_description : "";
    return desc ? `${err}: ${desc}` : err;
  } catch {
    return "oauth_token_error";
  }
}
