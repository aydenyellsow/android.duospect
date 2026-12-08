import { Server } from '@modelcontextprotocol/sdk/server/index.js';
import {
  CallToolRequestSchema,
  ErrorCode,
  ListToolsRequestSchema,
  McpError,
} from '@modelcontextprotocol/sdk/types.js';
import { SupabaseClient } from '@supabase/supabase-js';
import { Database } from '../types/database';
import { OPERATION_BY_NAME, OPERATIONS } from '../registry/operations';
import { formatZodError, zodToJsonSchema } from '../registry/schema';

export function registerTools(
  server: Server,
  supabase: SupabaseClient<Database>,
  currentUserId: string,
  authPageUrl = 'https://duospect.pages.dev'
) {
  server.setRequestHandler(ListToolsRequestSchema, async () => {
    return {
      tools: OPERATIONS.map((op) => ({
        name: op.name,
        description: op.description,
        inputSchema: zodToJsonSchema(op.input),
      })),
    };
  });

  server.setRequestHandler(CallToolRequestSchema, async (request) => {
    const { name, arguments: args } = request.params;

    if (!currentUserId) {
      return {
        isError: true,
        content: [
          {
            type: 'text',
            text: `Authentication required. Please configure your Authorization token from ${authPageUrl} in mcp_config.json, or complete OAuth login.`,
          },
        ],
      };
    }

    const op = OPERATION_BY_NAME.get(name);
    if (!op) {
      throw new McpError(ErrorCode.MethodNotFound, `Unknown tool: ${name}`);
    }

    const parsed = op.input.safeParse(args ?? {});
    if (!parsed.success) {
      throw new McpError(ErrorCode.InvalidParams, formatZodError(parsed.error));
    }

    try {
      const result = await op.execute(parsed.data, {
        supabase,
        userId: currentUserId,
      });

      return {
        content: [
          {
            type: 'text',
            text: JSON.stringify(result, null, 2),
          },
        ],
      };
    } catch (err: any) {
      if (err instanceof McpError) {
        throw err;
      }
      return {
        isError: true,
        content: [
          {
            type: 'text',
            text: `Error executing ${name}: ${err.message || String(err)}`,
          },
        ],
      };
    }
  });
}
