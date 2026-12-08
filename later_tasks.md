# Later Tasks

## One-Shot AI Ergonomics

- Store `timezone` on `profiles` (or pass it in context).
- Add MCP server-level `instructions` in `src/index.ts`.
- Expose a single `get_context` tool returning `profile_md`, spaces + `space_md`, actions + `action_md`, open prospects, and recent entries in one call.
- Accept an array in batch `create_entries` and `update_entries` tools so one conversational message maps to one clean tool call.
