import { getAllowedScopes, getEnv, jsonResponse } from "../../lib/oauth-shared.mjs";

export default async () => {
  const clientId = getEnv("GOOGLE_CLIENT_ID");
  const hasSecret = Boolean(getEnv("GOOGLE_CLIENT_SECRET"));
  if (!clientId || !hasSecret) {
    return jsonResponse(
      { error: "OAuth broker is not configured (set GOOGLE_CLIENT_ID and GOOGLE_CLIENT_SECRET)." },
      503
    );
  }
  return jsonResponse({
    client_id: clientId,
    scopes: getAllowedScopes(),
  });
};

export const config = {
  path: "/oauth/config",
  method: ["GET"],
};
