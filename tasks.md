# Duospect Tasks

> Note on design intent: **Spaces are trusted**, so space members being able to edit other members' entries in the same space is intentional (though only the creator can delete an entry).

---

## High Priority — Bugs & Drift to Fix

- [x] **Fix silent false-success on deletes (`mcp` branch)**
  - `deleteEntry` (`src/tools/entries.ts`) and `deleteAction` (`src/tools/actions.ts`) now chain `.select('id')` on `.delete()` and throw an error if 0 rows were deleted.

- [x] **Fix `POST /api/entries` default timestamp constraint crash (`mcp` branch)**
  - Fixed in `src/registry/operations.ts`: omitted `end_time` defaults to `>= start_time + 1s` instead of the identical `now` timestamp (revisit DB constraint `CHECK (end_time >= start_time)` if true zero-duration logs are desired).

- [x] **Fix `listEntries` time-window overlap filtering & `limit` handling (`mcp` branch)**
  - `listEntries` (`src/tools/entries.ts`) now filters overlapping intervals (`end_time >= start`, `start_time <= end`) and clamps `limit` cleanly (`1..500`, default `50`).

- [x] **Sync REST (`/api/*`), `openapi.json`, and MCP tools (`mcp` branch)**
  - Unified all 17 operations into a single Zod-backed operation registry (`src/registry/operations.ts`, `src/registry/schema.ts`, `src/registry/rest.ts`, `src/tools/index.ts`, `src/openapi.ts`).
  - `/api/members` (`GET`), `/api/spaces/leave` (`POST`), `created_by`, `metadata`, and `start=all` documentation are now derived from one source of truth.

- [x] **Handle JSON-RPC batch requests in unauthenticated 401 check (`mcp` branch)**
  - `isMcpToolCallPayload` (`src/index.ts`) inspects both single JSON-RPC objects and batch arrays.

- [x] **Clean up `main` vs `mcp` repo artifacts**
  - `main` cleaned up to hold only the Cloudflare Pages frontend (`public/index.html`, `public/_redirects`, `README.md`), while `mcp` holds the Worker and canonical Supabase migrations.

---

## Security & Auth Priorities

- [x] **Restrict `profiles` SELECT RLS policy**
  - Applied `20261128000000_restrict_profiles_rls.sql`: `profiles` `SELECT` is now scoped to `(SELECT auth.uid()) = id` or users sharing a `space_id` via `public.is_space_member(sm.space_id)`.

- [x] **Fix OAuth open redirect, URL token leakage & client/PKCE/JWKS validation**
  - Replaced custom Worker OAuth (`src/oauth/*`, Workers KV, `SessionCoordinator` DO) with **Supabase Auth's built-in OAuth 2.1 Server**, RFC 9728 `/.well-known/oauth-protected-resource`, `getClaims()` JWKS verification in `src/auth.ts`, and `/oauth/consent` UI in `main:public/index.html`.
