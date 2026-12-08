import { Server } from '@modelcontextprotocol/sdk/server/index.js';
import { WebStandardStreamableHTTPServerTransport } from '@modelcontextprotocol/sdk/server/webStandardStreamableHttp.js';
import { createClient } from '@supabase/supabase-js';
import { Database } from './types/database';
import { createAuthenticatedClient } from './auth';
import { registerTools } from './tools/index';
import { getOpenApiSpec } from './openapi';
import { handleRestRequest } from './registry/rest';

const CORS_HEADERS = {
  'Access-Control-Allow-Origin': '*',
  'Access-Control-Allow-Methods': 'GET, POST, PUT, PATCH, OPTIONS, DELETE',
  'Access-Control-Allow-Headers': 'Content-Type, Authorization, Accept, Last-Event-ID, MCP-Protocol-Version',
  'Access-Control-Expose-Headers': 'Content-Type, MCP-Protocol-Version',
};

function isMcpToolCallPayload(parsed: unknown): boolean {
  const isCallMessage = (msg: unknown) =>
    Boolean(
      msg &&
        typeof msg === 'object' &&
        ((msg as { method?: unknown }).method === 'tools/call' ||
          (msg as { method?: unknown }).method === 'tools/invoke')
    );

  if (Array.isArray(parsed)) {
    return parsed.some(isCallMessage);
  }
  return isCallMessage(parsed);
}

function wwwAuthenticateHeader(baseUrl: string, error?: string): string {
  const resourceMeta = `${baseUrl}/.well-known/oauth-protected-resource`;
  return error
    ? `Bearer realm="${baseUrl}", resource_metadata="${resourceMeta}", error="${error}"`
    : `Bearer realm="${baseUrl}", resource_metadata="${resourceMeta}"`;
}

export default {
  async fetch(request: Request, env: Env): Promise<Response> {
    const url = new URL(request.url);
    const baseUrl = env.SERVER_BASE_URL || url.origin;

    // 1. Handle CORS Preflight
    if (request.method === 'OPTIONS') {
      return new Response(null, { headers: CORS_HEADERS });
    }

    // 2. OAuth 2.1 Protected Resource Metadata (RFC 9728) & OpenAPI Spec
    if (url.pathname === '/.well-known/oauth-protected-resource') {
      return new Response(
        JSON.stringify(
          {
            resource: baseUrl,
            authorization_servers: [`${env.SUPABASE_URL}/auth/v1`],
            scopes_supported: ['openid', 'email', 'profile'],
            bearer_methods_supported: ['header'],
          },
          null,
          2
        ),
        {
          headers: {
            ...CORS_HEADERS,
            'Content-Type': 'application/json',
          },
        }
      );
    }

    if (url.pathname === '/openapi.json' || url.pathname === '/swagger.json') {
      return new Response(JSON.stringify(getOpenApiSpec(baseUrl, env.SUPABASE_URL), null, 2), {
        headers: {
          ...CORS_HEADERS,
          'Content-Type': 'application/json',
        },
      });
    }

    // 3. REST Endpoints for Custom GPT Actions / Gemini Extensions
    if (url.pathname.startsWith('/api/')) {
      const authHeader = request.headers.get('Authorization');
      if (!authHeader) {
        return new Response(
          JSON.stringify({ error: 'unauthorized', message: 'Missing Authorization header' }),
          {
            status: 401,
            headers: {
              ...CORS_HEADERS,
              'Content-Type': 'application/json',
              'WWW-Authenticate': wwwAuthenticateHeader(baseUrl),
            },
          }
        );
      }

      let supabaseClient;
      let userId = '';
      try {
        const authContext = await createAuthenticatedClient(authHeader, env);
        supabaseClient = authContext.client;
        userId = authContext.userId;
      } catch (err: any) {
        return new Response(
          JSON.stringify({ error: 'unauthorized', message: err.message || 'Unauthorized' }),
          {
            status: 401,
            headers: {
              ...CORS_HEADERS,
              'Content-Type': 'application/json',
              'WWW-Authenticate': wwwAuthenticateHeader(baseUrl, 'invalid_token'),
            },
          }
        );
      }

      return handleRestRequest(request, url, supabaseClient, userId, CORS_HEADERS);
    }

    // 4. Health & Status Check (non-MCP GET /)
    if (
      request.method === 'GET' &&
      url.pathname === '/' &&
      !request.headers.get('accept')?.includes('text/event-stream')
    ) {
      return new Response(
        JSON.stringify(
          {
            name: 'duospect-mcp',
            status: 'operational',
            transport: 'streamable-http',
            oauth_protected_resource: `${baseUrl}/.well-known/oauth-protected-resource`,
            authorization_server: `${env.SUPABASE_URL}/auth/v1`,
            auth_page: env.AUTH_PAGE_URL,
            version: '0.1.0',
          },
          null,
          2
        ),
        {
          headers: {
            ...CORS_HEADERS,
            'Content-Type': 'application/json',
          },
        }
      );
    }

    // 5. MCP Protocol Endpoints (/ or /mcp)
    const authHeader = request.headers.get('Authorization');
    let supabaseClient;
    let userId = '';

    let isToolCall = false;
    let requestBodyText: string | null = null;

    if (request.method === 'POST') {
      try {
        requestBodyText = await request.text();
        if (requestBodyText) {
          const parsed = JSON.parse(requestBodyText);
          isToolCall = isMcpToolCallPayload(parsed);
        }
      } catch {
        // Not JSON or empty body
      }
    }

    if (authHeader) {
      try {
        const authContext = await createAuthenticatedClient(authHeader, env);
        supabaseClient = authContext.client;
        userId = authContext.userId;
      } catch (err: any) {
        return new Response(
          JSON.stringify({
            error: 'unauthorized',
            error_description: err.message || 'Authentication failed',
          }),
          {
            status: 401,
            headers: {
              ...CORS_HEADERS,
              'Content-Type': 'application/json',
              'WWW-Authenticate': wwwAuthenticateHeader(baseUrl, 'invalid_token'),
            },
          }
        );
      }
    } else {
      if (isToolCall) {
        return new Response(
          JSON.stringify({
            jsonrpc: '2.0',
            error: {
              code: -32001,
              message: 'Authentication required. Please authenticate via OAuth.',
            },
            id: null,
          }),
          {
            status: 401,
            headers: {
              ...CORS_HEADERS,
              'Content-Type': 'application/json',
              'WWW-Authenticate': wwwAuthenticateHeader(baseUrl, 'unauthorized'),
            },
          }
        );
      }

      supabaseClient = createClient<Database>(env.SUPABASE_URL, env.SUPABASE_ANON_KEY);
    }

    // Normalize request headers for MCP streamable HTTP transport
    const reqHeaders = new Headers(request.headers);
    const acceptParts = (reqHeaders.get('accept') || '')
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean);
    if (!acceptParts.some((part) => part.includes('application/json'))) {
      acceptParts.push('application/json');
    }
    if (!acceptParts.some((part) => part.includes('text/event-stream'))) {
      acceptParts.push('text/event-stream');
    }
    reqHeaders.set('accept', acceptParts.join(', '));

    const normalizedRequest = new Request(request.url, {
      method: request.method,
      headers: reqHeaders,
      body: requestBodyText !== null ? requestBodyText : request.body,
      // @ts-ignore
      duplex: 'half',
    });

    const server = new Server(
      {
        name: 'duospect',
        version: '0.1.0',
      },
      {
        capabilities: {
          tools: {},
        },
      }
    );

    registerTools(server, supabaseClient, userId, env.AUTH_PAGE_URL);

    const transport = new WebStandardStreamableHTTPServerTransport({
      enableJsonResponse: true,
    });

    await server.connect(transport);

    const mcpResponse = await transport.handleRequest(normalizedRequest);

    const resHeaders = new Headers(mcpResponse.headers);
    for (const [key, val] of Object.entries(CORS_HEADERS)) {
      if (!resHeaders.has(key)) {
        resHeaders.set(key, val);
      }
    }

    return new Response(mcpResponse.body, {
      status: mcpResponse.status,
      statusText: mcpResponse.statusText,
      headers: resHeaders,
    });
  },
} satisfies ExportedHandler<Env>;
