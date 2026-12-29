# RupeeRaid staging API

The Worker exposes the Android client's shared catalog routes using the attached ITAD OpenAPI 2.11.0 contract. Each request needs an ITAD OAuth access token with the `user_info` scope and an ITAD username on the staging allowlist.

| RupeeRaid | ITAD | Input |
| --- | --- | --- |
| `GET /v1/games/search` | `GET /games/search/v1` | `title` and optional `results` from 1 to 100 |
| `POST /v1/games/prices` | `POST /games/prices/v3` | JSON array of 1–200 ITAD UUIDs, explicit `country`, optional `vouchers`, `deals`, `shops`, and `capacity` |
| `GET /v1/games/info/v2` | `GET /games/info/v2` | Game ID |
| `GET /v1/stats/waitlist/v1` | `GET /stats/waitlist/v1` | Game ID and country |
| `GET /v1/games/history/v2` | `GET /games/history/v2` | Game ID, country, optional shops and timestamp |
| `GET /v1/games/bundles/v2` | `GET /games/bundles/v2` | Game ID, country, optional expired flag |
| `GET /v1/games/giveaways/v1` | `GET /games/giveaways/v1` | Game ID and optional expired flag |
| `POST /v1/games/{storelow/v2,historylow/v1,subs/v1}` | Matching `POST /games/…` endpoint | JSON array of ITAD game IDs and country, plus optional shops for store lows |
| `POST /v1/lookup/shop/{61,35,16}/id/v1` | Matching ITAD lookup endpoint | JSON array of ITAD game IDs |
| `POST /v1/lookup/id/shop/61/v1` | `POST /lookup/id/shop/61/v1` | JSON array of Steam app, package or bundle paths |

The Worker forwards each endpoint's documented JSON shape. The two shop lookup operations use the keyless option documented by ITAD. Expected errors return an `error` code and `message`. Rate limits return `429` with `Retry-After` in seconds. Android uses its existing direct ITAD OAuth connection for account lists, notes, and deal feeds. Public page fallbacks for editorial data, relations, and Steam packages remain on their existing direct paths. [Server migration plan](../SERVER-MIGRATION-PLAN.md)

## Run the local checks

Use Node.js 22 or later. From this directory:

```powershell
npm.cmd ci
npm.cmd run check
npm.cmd test
```

The test command bundles the Worker without deploying it, then exercises it in Miniflare with simulated ITAD profile and catalog responses. It requires no Cloudflare account, live ITAD key, or external API calls.

## Provision staging

1. Set `ITAD_PILOT_USERNAMES` in `wrangler.jsonc` to the permitted ITAD username or comma-separated list, using the exact spelling returned by ITAD. An empty pilot configuration keeps the routes closed.
2. After confirming the intended use and actual quota in ITAD app settings, set `UPSTREAM_REQUESTS_PER_FIVE_MINUTES` below that quota. The staging limit is 100 upstream calls per five minutes across the routes, including ITAD profile checks, with 100 proxy requests per user per minute. Leave room for any other callers using the same key.
3. Log in to the owner-controlled Cloudflare account with `npx wrangler login`. Use `npx wrangler secret put ITAD_API_KEY` and enter the approved key at the prompt. Confirm the account and staging Worker name before deploying with `npx wrangler deploy`. Use the URL Wrangler prints for the Android staging integration. [Cloudflare secrets setup](https://developers.cloudflare.com/workers/configuration/secrets/)
4. Smoke-test with an approved ITAD pilot account, then use the staging URL when wiring Android. Search and price caching default to zero. Enable them separately with `SEARCH_CACHE_SECONDS` and `PRICE_CACHE_SECONDS` once cache lifetimes are confirmed. Monitor hosted CPU and response sizes during the pilot.

The Worker validates sessions through ITAD and can reuse a successful profile check for up to 5 minutes (capped by the token's `exp`), keyed by a hash of the access token. Pilot membership is checked on every request. To remove pilot access, remove the username from `ITAD_PILOT_USERNAMES` and redeploy.

## Android pilot build

From the Android project root, run `./gradlew.bat -PrupeeRaidStagingProxy=true :app:assembleRelease` and sign the result with the existing Android signing key. Open RupeeRaid with the allowlisted ITAD account, refresh Discover, then use the header search on Discover to look up a game. Open a result and check its store prices in the selected region, About, price history, historical lows, subscriptions, and community stats. [CI and in-app updates](CI-SETUP.md)

The pilot routes every supported Android catalog operation through the Worker. The APK needs only the existing ITAD sign-in. A build without the staging Gradle flag still uses the previously released behavior.
