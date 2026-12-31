import {
  GOOGLE_TOKEN_ENDPOINT,
  GOOGLE_USERINFO_ENDPOINT,
  LOOPBACK_REDIRECT_RE,
  checkRateLimit,
  getEnv,
  jsonResponse,
  readJsonBody,
  sanitizeGoogleError,
} from "../../lib/oauth-shared.mjs";

export default async (req, context) => {
  const ip = context?.ip || req.headers.get("x-nf-client-connection-ip") || "unknown";
  if (!checkRateLimit(`exchange:${ip}`)) {
    return jsonResponse({ error: "Rate limit exceeded. Try again in a minute." }, 429);
  }

  const clientId = getEnv("GOOGLE_CLIENT_ID");
  const clientSecret = getEnv("GOOGLE_CLIENT_SECRET");
  if (!clientId || !clientSecret) {
    return jsonResponse({ error: "OAuth broker is not configured." }, 503);
  }

  const { data, error } = await readJsonBody(req);
  if (error) return error;

  const code = typeof data.code === "string" ? data.code.trim() : "";
  const redirectUri = typeof data.redirect_uri === "string" ? data.redirect_uri.trim() : "";
  const codeVerifier = typeof data.code_verifier === "string" ? data.code_verifier.trim() : "";

  if (!code) {
    return jsonResponse({ error: "Missing authorization code." }, 400);
  }
  if (!LOOPBACK_REDIRECT_RE.test(redirectUri)) {
    return jsonResponse({ error: "redirect_uri must be http://127.0.0.1:<port>/callback." }, 400);
  }
  if (codeVerifier.length < 43 || codeVerifier.length > 128) {
    return jsonResponse({ error: "Invalid PKCE code_verifier length." }, 400);
  }

  const form = new URLSearchParams({
    grant_type: "authorization_code",
    code,
    redirect_uri: redirectUri,
    client_id: clientId,
    client_secret: clientSecret,
    code_verifier: codeVerifier,
  });

  const tokenResp = await fetch(GOOGLE_TOKEN_ENDPOINT, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: form.toString(),
  });
  const tokenText = await tokenResp.text();
  if (!tokenResp.ok) {
    return jsonResponse(
      { error: `Google token exchange failed: ${sanitizeGoogleError(tokenText)}` },
      tokenResp.status >= 400 && tokenResp.status < 500 ? 400 : 502
    );
  }

  const tokenJson = JSON.parse(tokenText);
  const accessToken = typeof tokenJson.access_token === "string" ? tokenJson.access_token : "";
  if (!accessToken) {
    return jsonResponse({ error: "Google returned empty access_token." }, 502);
  }

  let email = "";
  try {
    const infoResp = await fetch(GOOGLE_USERINFO_ENDPOINT, {
      headers: { Authorization: `Bearer ${accessToken}` },
    });
    if (infoResp.ok) {
      const infoJson = await infoResp.json();
      if (typeof infoJson.email === "string") email = infoJson.email;
    }
  } catch {
    // Email lookup is optional convenience only.
  }

  return jsonResponse({
    access_token: accessToken,
    refresh_token: typeof tokenJson.refresh_token === "string" ? tokenJson.refresh_token : "",
    expires_in: Number.isFinite(Number(tokenJson.expires_in)) ? Number(tokenJson.expires_in) : 3600,
    email,
  });
};

export const config = {
  path: "/oauth/exchange",
  method: ["POST"],
};
