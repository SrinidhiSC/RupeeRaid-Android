const ITAD = "https://api.isthereanydeal.com";
const UUID = /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i;

export class InvalidRequest extends Error {}

export async function readBoundedText(stream: ReadableStream<Uint8Array> | null, limit: number) {
  if (!stream) return "";
  const reader = stream.getReader();
  const decoder = new TextDecoder("utf-8", { fatal: true, ignoreBOM: false });
  let bytes = 0;
  let text = "";
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) return text + decoder.decode();
      bytes += value.byteLength;
      if (bytes > limit) throw new InvalidRequest("Body exceeds the size limit.");
      text += decoder.decode(value, { stream: true });
    }
  } finally {
    // Cancellation is also safe after EOF. Avoid waiting on the other end.
    void reader.cancel().catch(() => {});
    reader.releaseLock();
  }
}

function expectParams(params: URLSearchParams, names: string[]) {
  for (const name of params.keys()) {
    if (!names.includes(name) || params.getAll(name).length > 1) {
      throw new InvalidRequest("Unknown or repeated query parameter.");
    }
  }
}

type Parameter = "id" | "country" | "shops" | "since" | "expired";

interface DetailRoute {
  method: "GET" | "POST";
  path: string;
  params: Parameter[];
  shape: "object" | "array";
  body?: "uuid" | "steam";
  keyless?: boolean;
}

const details: Record<string, DetailRoute> = {
  "/v1/games/info/v2": { method: "GET", path: "/games/info/v2", params: ["id"], shape: "object" },
  "/v1/stats/waitlist/v1": { method: "GET", path: "/stats/waitlist/v1", params: ["id", "country"], shape: "object" },
  "/v1/games/history/v2": { method: "GET", path: "/games/history/v2", params: ["id", "country", "shops", "since"], shape: "array" },
  "/v1/games/bundles/v2": { method: "GET", path: "/games/bundles/v2", params: ["id", "country", "expired"], shape: "array" },
  "/v1/games/giveaways/v1": { method: "GET", path: "/games/giveaways/v1", params: ["id", "expired"], shape: "array" },
  "/v1/games/storelow/v2": { method: "POST", path: "/games/storelow/v2", params: ["country", "shops"], shape: "array", body: "uuid" },
  "/v1/games/historylow/v1": { method: "POST", path: "/games/historylow/v1", params: ["country"], shape: "array", body: "uuid" },
  "/v1/games/subs/v1": { method: "POST", path: "/games/subs/v1", params: ["country"], shape: "array", body: "uuid" },
  "/v1/lookup/id/shop/61/v1": { method: "POST", path: "/lookup/id/shop/61/v1", params: [], shape: "object", body: "steam", keyless: true },
};
for (const shop of [61, 35, 16]) {
  const path = `/lookup/shop/${shop}/id/v1`;
  details["/v1" + path] = { method: "POST", path, params: [], shape: "object", body: "uuid", keyless: true };
}

export function detailRoute(path: string): DetailRoute | undefined {
  return Object.hasOwn(details, path) ? details[path] : undefined;
}

function countryCode(value: string | null) {
  if (!value || !/^[A-Za-z]{2}$/.test(value)) throw new InvalidRequest("Provide a two-letter country code.");
  return value.toUpperCase();
}

function shopIds(value: string) {
  const ids = value.split(",");
  if (ids.length > 100 || ids.some(id => !/^[1-9]\d{0,8}$/.test(id))) {
    throw new InvalidRequest("Provide up to 100 comma-separated numeric shop IDs.");
  }
  return [...new Set(ids.map(Number))].sort((a, b) => a - b).join(",");
}

export async function detailRequest(request: Request, params: URLSearchParams, route: DetailRoute) {
  expectParams(params, route.params);
  const url = new URL(route.path, ITAD);
  for (const name of route.params) {
    const value = params.get(name);
    if (name === "country") url.searchParams.set(name, countryCode(value));
    else if (name === "id") {
      if (!value || !UUID.test(value)) throw new InvalidRequest("Provide an ITAD game UUID.");
      url.searchParams.set(name, value.toLowerCase());
    } else if (value !== null) {
      if (name === "expired" && value !== "true" && value !== "false") throw new InvalidRequest("Expired must be true or false.");
      if (name === "since" && (value.length > 40 || !/^\d{4}-\d\d-\d\dT[\d:.]+(?:Z|[+-]\d\d:\d\d)$/i.test(value)
          || !Number.isFinite(Date.parse(value)))) throw new InvalidRequest("Since must be an ISO 8601 timestamp.");
      url.searchParams.set(name, name === "shops" ? shopIds(value) : value);
    }
  }
  const body = route.body ? await itemBatch(request, route.body === "uuid" ? UUID : /^(?:app|sub|bundle)\/[1-9]\d{0,9}$/) : undefined;
  return { url, body };
}

export function searchRoute(params: URLSearchParams) {
  expectParams(params, ["title", "results"]);
  const title = params.get("title")?.trim();
  const results = params.get("results") ?? "20";
  if (!title || title.length > 200 || /[\u0000-\u001f\u007f]/u.test(title)) {
    throw new InvalidRequest("Provide a title of 1 to 200 characters.");
  }
  if (!/^[1-9]\d{0,2}$/.test(results) || Number(results) > 100) {
    throw new InvalidRequest("Results must be an integer from 1 to 100.");
  }
  const url = new URL("/games/search/v1", ITAD);
  url.search = new URLSearchParams({ title, results }).toString();
  return { url, body: undefined };
}

export async function pricesRoute(request: Request, params: URLSearchParams) {
  expectParams(params, ["country", "vouchers", "deals", "capacity", "shops"]);
  const country = countryCode(params.get("country"));
  const url = new URL("/games/prices/v3", ITAD);
  url.searchParams.set("country", country);
  for (const name of ["vouchers", "deals"]) {
    const value = params.get(name);
    if (value === null) continue;
    if (value !== "true" && value !== "false") throw new InvalidRequest(`${name} must be true or false.`);
    url.searchParams.set(name, value);
  }
  const capacity = params.get("capacity");
  if (capacity !== null) {
    if (!/^\d{1,3}$/.test(capacity)) throw new InvalidRequest("Capacity must be an integer from 0 to 999.");
    if (Number(capacity) > 0) url.searchParams.set("capacity", String(Number(capacity)));
  }
  const shops = params.get("shops");
  if (shops !== null) url.searchParams.set("shops", shopIds(shops));
  return { url, body: await itemBatch(request, UUID) };
}

async function itemBatch(request: Request, idPattern: RegExp) {
  if (request.headers.get("Content-Type")?.split(";")[0].trim().toLowerCase() !== "application/json") {
    throw new InvalidRequest("Provide an application/json body.");
  }
  let games: unknown;
  try {
    games = JSON.parse(await readBoundedText(request.body, 12_000));
  } catch {
    throw new InvalidRequest("Provide a JSON array of game IDs within 12 KB.");
  }
  if (!Array.isArray(games) || !games.length || games.length > 200
      || games.some(id => typeof id !== "string" || !idPattern.test(id))) {
    throw new InvalidRequest("Provide 1 to 200 IDs in the format required by this route.");
  }
  const ids = [...new Set((games as string[]).map(id => id.toLowerCase()))].sort();
  return JSON.stringify(ids);
}
