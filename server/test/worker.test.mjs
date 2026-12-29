import assert from "node:assert/strict";
import { after, before, test } from "node:test";
import { Miniflare, Response } from "miniflare";

const valid = "fixture.owner.token";
const secondToken = "fixture.second.token";
const games = ["01849783-6a26-7147-ab32-71804ca47e8e", "01849782-1017-7389-8de4-c97c587fd7e3"];

function fixture(overrides = {}) {
  const upstream = [];
  const validated = [];
  const worker = new Miniflare({
    modules: true,
    scriptPath: "dist/index.js",
    compatibilityDate: "2025-12-13",
    durableObjects: { LIMITS: { className: "RequestLimits", useSQLite: true } },
    ratelimits: { AUTH_ATTEMPTS: { namespace_id: "222034", simple: { limit: 30, period: 60 } } },
    bindings: {
      ITAD_PILOT_USERNAMES: "owner,second-pilot", ITAD_API_KEY: "fixture-key",
      REQUESTS_PER_USER_PER_MINUTE: 30, UPSTREAM_REQUESTS_PER_FIVE_MINUTES: 60,
      SEARCH_CACHE_SECONDS: 60, PRICE_CACHE_SECONDS: 60, ...overrides,
    },
    outboundService: async request => {
      const url = new URL(request.url);
      assert.equal(url.hostname, "api.isthereanydeal.com");
      if (url.pathname === "/user/info/v2") {
        assert.equal(request.method, "GET");
        assert.equal(request.headers.has("ITAD-API-Key"), false);
        const auth = request.headers.get("Authorization");
        validated.push(auth);
        if (auth === "Bearer fixture.revoked.token") return new Response(null, { status: 401 });
        if (auth === "Bearer fixture.no-scope.token") return new Response(null, { status: 403 });
        if (auth === "Bearer fixture.redirect.token") {
          return new Response(null, { status: 302, headers: { Location: "https://invalid.example/redirect" } });
        }
        if (auth === "Bearer fixture.no-name.token") return Response.json({ username: null });
        return Response.json({ username: auth === `Bearer ${valid}` ? "owner"
          : auth === `Bearer ${secondToken}` ? "second-pilot" : "unapproved" });
      }
      assert.equal(request.headers.get("ITAD-API-Key"), url.pathname.startsWith("/lookup/") ? null : "fixture-key");
      assert.equal(request.headers.has("Authorization"), false);
      assert.equal(url.searchParams.has("key"), false);
      upstream.push({ url, method: request.method, body: await request.text() });
      if (url.searchParams.get("title") === "cooldown") {
        return new Response("upstream internal detail", { status: 429, headers: { "Retry-After": "12" } });
      }
      if (["/games/info/v2", "/stats/waitlist/v1"].includes(url.pathname) || url.pathname.startsWith("/lookup/")) {
        return Response.json({ id: games[0] });
      }
      return Response.json([{ id: games[0], title: "Fixture game" }]);
    },
  });
  const request = (path, options = {}) => worker.dispatchFetch("https://staging.example" + path, options);
  return { worker, request, upstream, validated };
}

const headers = (jwt = valid) => ({ Authorization: `Bearer ${jwt}` });
const prices = (ids, init = {}) => ({
  method: "POST", body: JSON.stringify(ids), headers: { ...headers(), "Content-Type": "application/json" }, ...init,
});
let app;
before(() => { app = fixture(); });
after(() => app?.worker.dispose());

test("requires an ITAD-validated token for an approved account", async () => {
  const path = "/v1/games/search?title=Portal";
  assert.equal((await app.request(path)).status, 401);
  assert.equal((await app.request(path, { headers: headers("not-a-token") })).status, 401);
  for (const [credential, status] of [
    ["fixture.revoked.token", 401], ["fixture.no-scope.token", 403],
    ["fixture.no-name.token", 403], ["fixture.unapproved.token", 403],
    ["fixture.redirect.token", 503],
  ]) {
    assert.equal((await app.request(path, { headers: headers(credential) })).status, status);
  }
  assert.equal(app.upstream.length, 0);
  assert.equal(app.validated.length, 5);
});

test("restricts routes and validates all inputs before forwarding", async () => {
  assert.equal((await app.request("/v1/waitlist", { headers: headers() })).status, 404);
  assert.equal((await app.request("/v1/games/search", { method: "POST", headers: headers() })).status, 405);
  for (const query of ["", "?title=a&results=101", "?title=a&title=b", "?title=a&key=other"]) {
    assert.equal((await app.request("/v1/games/search" + query, { headers: headers() })).status, 400);
  }
  for (const ids of [[], ["invalid"], Array(201).fill(games[0])]) {
    assert.equal((await app.request("/v1/games/prices?country=IN", prices(ids))).status, 400);
  }
  assert.equal((await app.request("/v1/games/prices", prices(games))).status, 400);
  assert.equal(app.upstream.length, 0);
});

test("proxies search to ITAD and checks authentication even for cached responses", async () => {
  const path = "/v1/games/search?title=Portal&results=25";
  const response = await app.request(path, { headers: headers() });
  assert.equal(response.status, 200);
  assert.equal(response.headers.get("Cache-Control"), "no-store");
  assert.equal((await response.json())[0].title, "Fixture game");
  assert.equal(app.upstream[0].url.pathname, "/games/search/v1");
  assert.equal(app.upstream[0].url.searchParams.get("results"), "25");
  assert.equal((await app.request(path)).status, 401);
  assert.equal((await app.request(path, { headers: headers() })).status, 200);
  assert.equal(app.upstream.length, 1);
});

test("canonicalizes price batches and keeps different countries out of the same cache entry", async () => {
  const first = await app.request("/v1/games/prices?country=in&shops=61,35&vouchers=true", prices(games));
  assert.equal(first.status, 200);
  await first.json();
  const second = await app.request("/v1/games/prices?vouchers=true&shops=35,61&country=IN", prices([...games].reverse()));
  assert.equal(second.status, 200);
  assert.equal((await app.request("/v1/games/prices?country=US&shops=61,35&vouchers=true", prices(games))).status, 200);
  const priceRequests = app.upstream.filter(item => item.method === "POST");
  assert.deepEqual(priceRequests.map(item => item.url.searchParams.get("country")), ["IN", "US"]);
  assert.equal(priceRequests[0].url.pathname, "/games/prices/v3");
  assert.equal(priceRequests[0].url.searchParams.get("shops"), "35,61");
  assert.deepEqual(JSON.parse(priceRequests[0].body), [...games].sort());
});

test("forwards every migrated detail and shop lookup using the documented method and parameters", async t => {
  const detail = fixture();
  t.after(() => detail.worker.dispose());
  const id = games[0];
  const timestamp = "1970-01-01T00:00:00Z";
  const gets = [
    "/games/info/v2?id=" + id,
    "/stats/waitlist/v1?id=" + id + "&country=IN",
    "/games/history/v2?id=" + id + "&country=IN&since=" + encodeURIComponent(timestamp),
    "/games/bundles/v2?id=" + id + "&country=IN&expired=true",
    "/games/giveaways/v1?id=" + id + "&expired=true",
  ];
  for (const path of gets) {
    assert.equal((await detail.request("/v1" + path, { headers: headers() })).status, 200, path);
  }
  const posts = [
    "/games/storelow/v2?country=IN", "/games/historylow/v1?country=IN", "/games/subs/v1?country=IN",
    "/lookup/shop/61/id/v1", "/lookup/shop/35/id/v1", "/lookup/shop/16/id/v1",
    "/lookup/id/shop/61/v1",
  ];
  for (const path of posts) {
    const ids = path.startsWith("/lookup/id/") ? ["bundle/42", "sub/12"] : games;
    assert.equal((await detail.request("/v1" + path, prices(ids))).status, 200, path);
  }
  assert.deepEqual(detail.upstream.map(({ url, method }) => method + " " + url.pathname),
    [...gets.map(path => "GET " + path.split("?")[0]), ...posts.map(path => "POST " + path.split("?")[0])]);
  assert.equal(detail.upstream[2].url.searchParams.get("since"), timestamp);
  assert.equal(detail.upstream[3].url.searchParams.get("expired"), "true");
  for (const path of [
    "/v1/games/info/v2?id=bad", "/v1/games/info/v2?id=" + id + "&key=bad",
    "/v1/games/history/v2?id=" + id + "&country=IN&since=yesterday",
  ]) assert.equal((await detail.request(path, { headers: headers() })).status, 400, path);
  assert.equal((await detail.request("/v1/lookup/id/shop/61/v1", prices(["https://example.com/"]))).status, 400);
  assert.equal((await detail.request("/v1/lookup/shop/99/id/v1", prices(games))).status, 404);
  assert.equal(detail.upstream.length, gets.length + posts.length);
});

test("limits repeated requests by verified ITAD account", async t => {
  const limited = fixture({ REQUESTS_PER_USER_PER_MINUTE: 1 });
  t.after(() => limited.worker.dispose());
  assert.equal((await limited.request("/v1/games/search?title=a", { headers: headers() })).status, 200);
  const repeat = await limited.request("/v1/games/search?title=a", { headers: headers() });
  assert.equal((await repeat.json()).error, "user_rate_limit");
  assert.ok(Number(repeat.headers.get("Retry-After")) > 0);
  assert.equal((await limited.request("/v1/games/search?title=b", { headers: headers(secondToken) })).status, 200);
  assert.equal(limited.upstream.length, 2);
});

test("reuses a verified profile across a burst of distinct game calls", async t => {
  const limited = fixture({ UPSTREAM_REQUESTS_PER_FIVE_MINUTES: 5, SEARCH_CACHE_SECONDS: 0 });
  t.after(() => limited.worker.dispose());
  for (const title of ["Portal", "Hades", "Elden Ring", "Hollow Knight"]) {
    const response = await limited.request("/v1/games/search?title=" + encodeURIComponent(title), { headers: headers() });
    assert.equal(response.status, 200);
  }
  assert.equal(limited.validated.length, 1);
  assert.equal(limited.upstream.length, 4);
  const exhausted = await limited.request("/v1/games/search?title=Terraria", { headers: headers() });
  assert.equal(exhausted.status, 429);
});

test("counts profile checks and catalog fetches against the same shared budget", async t => {
  const limited = fixture({ UPSTREAM_REQUESTS_PER_FIVE_MINUTES: 4 });
  t.after(() => limited.worker.dispose());
  const responses = await Promise.all([
    limited.request("/v1/games/search?title=a", { headers: headers() }),
    limited.request("/v1/games/search?title=b", { headers: headers() }),
    limited.request("/v1/games/search?title=c", { headers: headers(secondToken) }),
  ]);
  assert.ok(responses.some(response => response.status === 429));
  assert.equal(limited.upstream.length + limited.validated.length, 4);
});

test("honors ITAD Retry-After across users and hides the upstream error body", async t => {
  const limited = fixture();
  t.after(() => limited.worker.dispose());
  const response = await limited.request("/v1/games/search?title=cooldown", { headers: headers() });
  assert.equal(response.status, 429);
  assert.equal(response.headers.get("Retry-After"), "12");
  assert.equal((await response.json()).error, "upstream_rate_limit");
  const second = await limited.request("/v1/games/search?title=another", {
    headers: headers(secondToken),
  });
  assert.equal(second.status, 429);
  assert.equal(limited.upstream.length, 1);
});

test("caches public detail routes when cache TTLs are configured", async t => {
  const cached = fixture({ SEARCH_CACHE_SECONDS: 60, PRICE_CACHE_SECONDS: 60 });
  t.after(() => cached.worker.dispose());
  const infoPath = "/v1/games/info/v2?id=" + games[0];
  const lowPath = "/v1/games/storelow/v2?country=IN";
  assert.equal((await cached.request(infoPath, { headers: headers() })).status, 200);
  assert.equal((await cached.request(infoPath, { headers: headers() })).status, 200);
  assert.equal((await cached.request(lowPath, prices(games))).status, 200);
  assert.equal((await cached.request(lowPath, prices([...games].reverse()))).status, 200);
  assert.equal(cached.upstream.length, 2);
});
