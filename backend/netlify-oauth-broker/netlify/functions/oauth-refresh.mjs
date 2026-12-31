import {
  GOOGLE_TOKEN_ENDPOINT,
  checkRateLimit,
  getEnv,
  jsonResponse,
  readJsonBody,
  sanitizeGoogleError,
} from "../../lib/oauth-shared.mjs";

export default async (req, context) => {
  const ip = context?.ip || req.headers.get("x-nf-client-connection-ip") || "unknown";
  if (!checkRateLimit(`refresh:${ip}`)) {
    return jsonResponse({ error: "Rate limit exceeded. Try again in a minute." }, 429);
  }

  const clientId = getEnv("GOOGLE_CLIENT_ID");
  const clientSecret = getEnv("GOOGLE_CLIENT_SECRET");
  if (!clientId || !clientSecret) {
    return jsonResponse({ error: "OAuth broker is not configured." }, 503);
  }

  const { data, error } = await readJsonBody(req);
  if (error) return error;

  const refreshToken = typeof data.refresh_token === "string" ? data.refresh_token.trim() : "";
  if (!refreshToken) {
    return jsonResponse({ error: "Missing refresh_token." }, 400);
  }

  const form = new URLSearchParams({
    grant_type: "refresh_token",
    refresh_token: refreshToken,
    client_id: clientId,
    client_secret: clientSecret,
  });

  const tokenResp = await fetch(GOOGLE_TOKEN_ENDPOINT, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: form.toString(),
  });
  const tokenText = await tokenResp.text();
  if (!tokenResp.ok) {
    return jsonResponse(
      { error: `Google token refresh failed: ${sanitizeGoogleError(tokenText)}` },
      tokenResp.status >= 400 && tokenResp.status < 500 ? 400 : 502
    );
  }

  const tokenJson = JSON.parse(tokenText);
  const accessToken = typeof tokenJson.access_token === "string" ? tokenJson.access_token : "";
  if (!accessToken) {
    return jsonResponse({ error: "Google returned empty access_token." }, 502);
  }

  return jsonResponse({
    access_token: accessToken,
    expires_in: Number.isFinite(Number(tokenJson.expires_in)) ? Number(tokenJson.expires_in) : 3600,
  });
};

export const config = {
  path: "/oauth/refresh",
  method: ["POST"],
};
