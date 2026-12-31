import { jsonResponse } from "../../lib/oauth-shared.mjs";

export default async () => {
  return jsonResponse({ ok: true, service: "voice-trainer-oauth-broker" });
};

export const config = {
  path: "/health",
  method: ["GET"],
};
