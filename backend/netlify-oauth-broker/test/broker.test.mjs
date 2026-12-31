import assert from "node:assert/strict";
import test from "node:test";
import healthHandler from "../netlify/functions/health.mjs";
import configHandler from "../netlify/functions/oauth-config.mjs";
import exchangeHandler from "../netlify/functions/oauth-exchange.mjs";
import refreshHandler from "../netlify/functions/oauth-refresh.mjs";

const VALID_VERIFIER = "a".repeat(64);

function withEnv(vars, fn) {
  const backup = {};
  for (const [k, v] of Object.entries(vars)) {
    backup[k] = process.env[k];
    if (v === undefined) delete process.env[k];
    else process.env[k] = v;
  }
  return Promise.resolve()
    .then(fn)
    .finally(() => {
      for (const [k, v] of Object.entries(backup)) {
        if (v === undefined) delete process.env[k];
        else process.env[k] = v;
      }
    });
}

test("GET /health returns ok", async () => {
  const res = await healthHandler(new Request("https://example.netlify.app/health"));
  assert.equal(res.status, 200);
  const body = await res.json();
  assert.equal(body.ok, true);
});

test("GET /oauth/config returns client_id and scopes without leaking client_secret", async () => {
  await withEnv(
    { GOOGLE_CLIENT_ID: "demo-client.apps.googleusercontent.com", GOOGLE_CLIENT_SECRET: "super-secret" },
    async () => {
      const res = await configHandler(new Request("https://example.netlify.app/oauth/config"));
      assert.equal(res.status, 200);
      const raw = await res.text();
      assert.equal(raw.includes("super-secret"), false);
      const body = JSON.parse(raw);
      assert.equal(body.client_id, "demo-client.apps.googleusercontent.com");
      assert.ok(Array.isArray(body.scopes) && body.scopes.length > 0);
    }
  );
});

test("POST /oauth/exchange rejects non-loopback redirect_uri and short verifier", async () => {
  await withEnv(
    { GOOGLE_CLIENT_ID: "cid", GOOGLE_CLIENT_SECRET: "sec", RATE_LIMIT_PER_MIN: "50" },
    async () => {
      const badRedirect = await exchangeHandler(
        new Request("https://example.netlify.app/oauth/exchange", {
          method: "POST",
          body: JSON.stringify({
            code: "abc",
            redirect_uri: "https://evil.example/callback",
            code_verifier: VALID_VERIFIER,
          }),
        }),
        { ip: "10.0.0.1" }
      );
      assert.equal(badRedirect.status, 400);

      const badVerifier = await exchangeHandler(
        new Request("https://example.netlify.app/oauth/exchange", {
          method: "POST",
          body: JSON.stringify({
            code: "abc",
            redirect_uri: "http://127.0.0.1:42311/callback",
            code_verifier: "short",
          }),
        }),
        { ip: "10.0.0.2" }
      );
      assert.equal(badVerifier.status, 400);
    }
  );
});

test("POST /oauth/exchange injects GOOGLE_CLIENT_SECRET server-side and returns tokens", async () => {
  const originalFetch = globalThis.fetch;
  let capturedForm = "";
  globalThis.fetch = async (url, init) => {
    if (String(url).includes("oauth2.googleapis.com/token")) {
      capturedForm = String(init?.body || "");
      return new Response(
        JSON.stringify({ access_token: "at_123", refresh_token: "rt_456", expires_in: 3600 }),
        { status: 200, headers: { "Content-Type": "application/json" } }
      );
    }
    if (String(url).includes("userinfo")) {
      return new Response(JSON.stringify({ email: "user@example.com" }), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    }
    throw new Error(`Unexpected fetch: ${url}`);
  };
  try {
    await withEnv(
      { GOOGLE_CLIENT_ID: "cid_server", GOOGLE_CLIENT_SECRET: "sec_server", RATE_LIMIT_PER_MIN: "50" },
      async () => {
        const res = await exchangeHandler(
          new Request("https://example.netlify.app/oauth/exchange", {
            method: "POST",
            body: JSON.stringify({
              code: "4/0code",
              redirect_uri: "http://127.0.0.1:42311/callback",
              code_verifier: VALID_VERIFIER,
            }),
          }),
          { ip: "10.0.0.3" }
        );
        assert.equal(res.status, 200);
        const body = await res.json();
        assert.equal(body.access_token, "at_123");
        assert.equal(body.refresh_token, "rt_456");
        assert.equal(body.email, "user@example.com");
        assert.ok(capturedForm.includes("client_id=cid_server"));
        assert.ok(capturedForm.includes("client_secret=sec_server"));
      }
    );
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test("POST /oauth/refresh injects GOOGLE_CLIENT_SECRET and returns fresh access_token", async () => {
  const originalFetch = globalThis.fetch;
  let capturedForm = "";
  globalThis.fetch = async (url, init) => {
    capturedForm = String(init?.body || "");
    return new Response(JSON.stringify({ access_token: "at_new", expires_in: 3500 }), {
      status: 200,
      headers: { "Content-Type": "application/json" },
    });
  };
  try {
    await withEnv(
      { GOOGLE_CLIENT_ID: "cid_server", GOOGLE_CLIENT_SECRET: "sec_server", RATE_LIMIT_PER_MIN: "50" },
      async () => {
        const res = await refreshHandler(
          new Request("https://example.netlify.app/oauth/refresh", {
            method: "POST",
            body: JSON.stringify({ refresh_token: "rt_456" }),
          }),
          { ip: "10.0.0.4" }
        );
        assert.equal(res.status, 200);
        const body = await res.json();
        assert.equal(body.access_token, "at_new");
        assert.equal(body.expires_in, 3500);
        assert.ok(capturedForm.includes("client_secret=sec_server"));
      }
    );
  } finally {
    globalThis.fetch = originalFetch;
  }
});
