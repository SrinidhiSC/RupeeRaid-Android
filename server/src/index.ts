import { RequestLimits } from "./limits";
import { detailRequest, detailRoute, InvalidRequest, pricesRoute, readBoundedText, searchRoute } from "./routes";

export { RequestLimits };

interface Env {
  ITAD_PILOT_USERNAMES: string;
  ITAD_API_KEY?: string;
  REQUESTS_PER_USER_PER_MINUTE: number;
  UPSTREAM_REQUESTS_PER_FIVE_MINUTES: number;
  SEARCH_CACHE_SECONDS: number;
  PRICE_CACHE_SECONDS: number;
  AUTH_ATTEMPTS: RateLimit;
  LIMITS: DurableObjectNamespace<RequestLimits>;
}

const PROFILE_REUSE_MS = 5 * 60_000;

async function sha256(value: string) {
  const bytes = new TextEncoder().encode(value);
  return [...new Uint8Array(await crypto.subtle.digest("SHA-256", bytes))]
    .map(byte => byte.toString(16).padStart(2, "0")).join("");
}

function profileExpiry(token: string, checkedAt: number) {
  // ITAD already accepted the token. Its exp can only shorten the reuse window.
  try {
    const raw = token.split(".")[1].replace(/-/g, "+").replace(/_/g, "/");
    const payload = raw.padEnd(raw.length + ((4 - (raw.length % 4)) % 4), "=");
    const exp = JSON.parse(atob(payload)).exp;
    if (Number.isSafeInteger(exp)) return Math.min(checkedAt + PROFILE_REUSE_MS, exp * 1000);
  } catch { /* Keep the verification window short for tokens without a readable expiry. */ }
  return checkedAt + PROFILE_REUSE_MS;
}

function error(status: number, code: string, message: string, headers: Record<string, string> = {}) {
  return Response.json({ error: code, message }, {
    status,
    headers: { "Cache-Control": "no-store", ...headers },
  });
}

function tooManyRequests(seconds: number, code: string) {
  return error(429, code, "Try again later.", { "Retry-After": String(seconds) });
}

function retryDelay(value: string | null) {
  if (value && /^\d+$/.test(value)) {
    const seconds = Number(value);
    if (Number.isSafeInteger(seconds * 1000 + Date.now())) return Math.max(1, seconds);
  }
  const time = value ? Date.parse(value) : NaN;
  return Number.isFinite(time) ? Math.max(1, Math.ceil((time - Date.now()) / 1000)) : 60;
}

async function cacheKey(origin: string, url: URL, method: string, body?: string) {
  const digest = await sha256(JSON.stringify([url.href, method, body ?? null]));
  return new Request(new URL(`/__cache/v1/${digest}`, origin));
}

function forClient(response: Response) {
  return new Response(response.body, {
    headers: { "Content-Type": "application/json; charset=utf-8", "Cache-Control": "no-store" },
  });
}

async function handle(request: Request, env: Env, ctx: ExecutionContext) {
  const url = new URL(request.url);
  const search = url.pathname === "/v1/games/search";
  const prices = url.pathname === "/v1/games/prices";
  const detail = detailRoute(url.pathname);
  if (!search && !prices && !detail) return error(404, "not_found", "Unknown route.");
  const method = detail?.method ?? (search ? "GET" : "POST");
  if (request.method !== method) return error(405, "method_not_allowed", "Unsupported method.", { Allow: method });

  const token = /^Bearer ([\w-]+\.[\w-]+\.[\w-]+)$/i.exec(request.headers.get("Authorization") ?? "")?.[1];
  const authError = () => error(401, "unauthorized", "A valid IsThereAnyDeal access token is required.", {
    "WWW-Authenticate": "Bearer",
  });
  if (!token) return authError();

  const { url: upstreamUrl, body } = detail
    ? await detailRequest(request, url.searchParams, detail)
    : search
    ? searchRoute(url.searchParams)
    : await pricesRoute(request, url.searchParams);
  const userLimit = env.REQUESTS_PER_USER_PER_MINUTE;
  const sharedLimit = env.UPSTREAM_REQUESTS_PER_FIVE_MINUTES;
  const allowedUsers = (env.ITAD_PILOT_USERNAMES ?? "").split(",").map(username => username.trim()).filter(Boolean);
  if (!Number.isInteger(userLimit) || userLimit < 1 || !Number.isInteger(sharedLimit) || sharedLimit < 1
      || !env.ITAD_API_KEY?.trim() || !allowedUsers.length) {
    return error(503, "not_configured", "The API connection is not configured.");
  }

  const budget = env.LIMITS.getByName("itad-shared");
  const digest = await sha256(token);
  let username: unknown = await budget.verifiedUsername(digest);
  if (username === undefined) {
    const clientAddress = request.headers.get("CF-Connecting-IP") ?? "unknown";
    if (!(await env.AUTH_ATTEMPTS.limit({ key: clientAddress })).success) {
      return tooManyRequests(60, "auth_rate_limit");
    }
    const authDelay = await budget.reserve(sharedLimit, 300);
    if (authDelay) return tooManyRequests(authDelay, "upstream_rate_limit");
    const checkedAt = Date.now();
    try {
    const profile = await fetch("https://api.isthereanydeal.com/user/info/v2", {
      headers: { Accept: "application/json", Authorization: `Bearer ${token}`, "Cache-Control": "no-store" },
      cf: { cacheTtl: 0 }, redirect: "manual", signal: AbortSignal.timeout(5000),
    });
    if (!profile.ok) {
      void profile.body?.cancel().catch(() => {});
      if (profile.status === 401) return authError();
      if (profile.status === 403) return error(403, "itad_profile_access_required", "ITAD account access is required.");
      if (profile.status === 429) {
        const seconds = retryDelay(profile.headers.get("Retry-After"));
        await budget.pause(seconds);
        return tooManyRequests(seconds, "upstream_rate_limit");
      }
      throw new Error();
    }
    const data = JSON.parse(await readBoundedText(profile.body, 8192));
    username = data?.username;
    } catch {
      return error(503, "itad_auth_unavailable", "ITAD sign-in could not be verified.");
    }
    if (typeof username === "string" && allowedUsers.includes(username)) {
      await budget.rememberProfile(digest, username, profileExpiry(token, checkedAt));
    }
  }
  if (typeof username !== "string" || !username || !allowedUsers.includes(username)) {
    return error(403, "pilot_access_required", "This ITAD account does not have pilot access.");
  }
  const userDelay = await env.LIMITS.getByName(`user:${username}`).reserve(userLimit, 60);
  if (userDelay) return tooManyRequests(userDelay, "user_rate_limit");

  const ttl = search
    ? env.SEARCH_CACHE_SECONDS
    : prices
    ? env.PRICE_CACHE_SECONDS
    : detail
    ? (url.pathname === "/v1/games/info/v2" || detail.keyless ? env.SEARCH_CACHE_SECONDS : env.PRICE_CACHE_SECONDS)
    : 0;
  const cache = Number.isInteger(ttl) && ttl > 0 ? await caches.open("rupeeraid-shared-v1") : undefined;
  const key = cache ? await cacheKey(url.origin, upstreamUrl, method, body) : undefined;
  if (cache && key) {
    const hit = await cache.match(key).catch(() => undefined);
    if (hit) return forClient(hit);
  }

  const upstreamDelay = await budget.reserve(sharedLimit, 300);
  if (upstreamDelay) return tooManyRequests(upstreamDelay, "upstream_rate_limit");
  const headers = new Headers({ Accept: "application/json" });
  if (!detail?.keyless) headers.set("ITAD-API-Key", env.ITAD_API_KEY!);
  if (body) headers.set("Content-Type", "application/json");
  let upstream;
  try {
    upstream = await fetch(upstreamUrl, { method, body, headers, redirect: "manual", signal: AbortSignal.timeout(8000) });
  } catch {
    return error(502, "upstream_unavailable", "ITAD could not be reached.");
  }
  if (upstream.status === 429) {
    void upstream.body?.cancel().catch(() => {});
    const seconds = retryDelay(upstream.headers.get("Retry-After"));
    await budget.pause(seconds);
    return tooManyRequests(seconds, "upstream_rate_limit");
  }
  if (!upstream.ok || !/^application\/json\b/i.test(upstream.headers.get("Content-Type") ?? "")) {
    void upstream.body?.cancel().catch(() => {});
    return error(502, "upstream_unavailable", "ITAD did not return the requested data.");
  }
  try {
    const json = await readBoundedText(upstream.body, 2_097_152);
    const payload = JSON.parse(json);
    const valid = detail?.shape === "object"
      ? payload !== null && typeof payload === "object" && !Array.isArray(payload)
      : Array.isArray(payload);
    if (!valid) throw new Error();
    const response = new Response(json, { headers: {
      "Content-Type": "application/json; charset=utf-8", "Cache-Control": `public, max-age=${ttl}`,
    } });
    if (cache && key) ctx.waitUntil(cache.put(key, response.clone()).catch(() => {}));
    return forClient(response);
  } catch {
    return error(502, "invalid_upstream_response", "ITAD returned an invalid or oversized response.");
  }
}

export default {
  async fetch(request, env, ctx) {
    try {
      return await handle(request, env, ctx);
    } catch (failure) {
      if (failure instanceof InvalidRequest) return error(400, "invalid_request", failure.message);
      return error(503, "service_unavailable", "The API is temporarily unavailable.");
    }
  },
} satisfies ExportedHandler<Env>;
