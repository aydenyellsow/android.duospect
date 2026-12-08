# Repository Guidelines

## Project Structure & Module Organization

Duospect is a TypeScript Cloudflare Worker that exposes MCP tools and a REST API backed by Supabase.

- `src/index.ts` is the Worker entry point. `src/auth.ts` and `src/oauth/` handle authentication and OAuth sessions.
- `src/registry/` defines operations, validation schemas, and REST routing. Update `src/registry/operations.ts` when changing the shared MCP, REST, or OpenAPI contract. `src/openapi.ts` builds the API specification.
- `src/tools/` contains domain logic for profiles, spaces, members, actions, and entries. `src/types/` contains environment and database types.
- `supabase/migrations/` contains timestamped SQL migrations. Worker bindings live in `wrangler.toml`, and the project icon is `duospect-icon.png` at the root.

## Build, Test, and Development Commands

- `npm ci` installs dependencies from the lockfile.
- `npm run dev` starts Wrangler in remote development mode for interactive testing.
- `npm run typecheck` checks strict TypeScript types without emitting files.
- `npm run build` type-checks and bundles the Worker into `dist/` using a deployment dry run.
- `npm run deploy` type-checks and publishes the Worker to Cloudflare.

## Coding Style & Naming Conventions

Follow the surrounding TypeScript style with two-space indentation, single quotes, and semicolons. Use camelCase for functions and variables, PascalCase for types and classes, and snake_case for MCP tool names and database fields. Keep request validation in the shared Zod schemas. Update `src/types/database.ts` when migrations change the schema. The project has no configured linter or formatter.

## Testing Guidelines

The repository currently has no automated test suite, test naming convention, or coverage threshold. Run `npm run build` before opening a PR. For operation changes, manually exercise the affected MCP tool and REST route, including invalid input and authorization failures. Check `/openapi.json` when changing an API contract.

## Commit & Pull Request Guidelines

Follow the history's Conventional Commit pattern with imperative subjects such as `feat: add OpenAPI spec` or `fix(db): correct entry grants`. In the PR, summarize the change and its verification, link related issues when available, and call out API contract changes, migrations, or required configuration.
