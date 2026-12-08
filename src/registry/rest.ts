import { SupabaseClient } from '@supabase/supabase-js';
import { Database } from '../types/database';
import { AppError } from '../tools/errors';
import { OPERATIONS, OperationDef } from './operations';
import { formatZodError, parseQueryParams } from './schema';

function matchesOperation(op: OperationDef, method: string, url: URL): boolean {
  if (op.rest.path !== url.pathname) return false;
  const methodMatches =
    op.rest.method === method || (op.rest.aliasMethods?.includes(method as any) ?? false);
  if (!methodMatches) return false;
  return op.rest.match ? op.rest.match(url) : true;
}

export async function handleRestRequest(
  request: Request,
  url: URL,
  supabase: SupabaseClient<Database>,
  userId: string,
  corsHeaders: Record<string, string>
): Promise<Response> {
  const op = OPERATIONS.find((candidate) => matchesOperation(candidate, request.method, url));
  if (!op) {
    return new Response(JSON.stringify({ error: 'not_found' }), {
      status: 404,
      headers: { ...corsHeaders, 'Content-Type': 'application/json' },
    });
  }

  const schema = op.restInput ?? op.input;

  try {
    let rawInput: Record<string, unknown>;
    if (op.rest.source === 'query') {
      rawInput = parseQueryParams(url.searchParams, schema);
    } else {
      let parsedBody: unknown;
      try {
        parsedBody = await request.json();
      } catch {
        return new Response(JSON.stringify({ error: 'Invalid JSON request body' }), {
          status: 400,
          headers: { ...corsHeaders, 'Content-Type': 'application/json' },
        });
      }
      if (!parsedBody || typeof parsedBody !== 'object' || Array.isArray(parsedBody)) {
        return new Response(JSON.stringify({ error: 'Request body must be a JSON object' }), {
          status: 400,
          headers: { ...corsHeaders, 'Content-Type': 'application/json' },
        });
      }
      rawInput = parsedBody as Record<string, unknown>;
    }

    if (op.rest.preprocess) {
      rawInput = op.rest.preprocess(rawInput, url);
    }

    const validation = schema.safeParse(rawInput);
    if (!validation.success) {
      return new Response(
        JSON.stringify({ error: `Validation error: ${formatZodError(validation.error)}` }),
        {
          status: 400,
          headers: { ...corsHeaders, 'Content-Type': 'application/json' },
        }
      );
    }

    const data = await op.execute(validation.data, { supabase, userId });
    return new Response(JSON.stringify(data), {
      headers: { ...corsHeaders, 'Content-Type': 'application/json' },
    });
  } catch (err: unknown) {
    if (err instanceof AppError) {
      return new Response(JSON.stringify({ error: err.message }), {
        status: err.statusCode,
        headers: { ...corsHeaders, 'Content-Type': 'application/json' },
      });
    }

    const message = err instanceof Error ? err.message : String(err);
    console.error(
      JSON.stringify({
        message: 'Unhandled REST error',
        method: request.method,
        path: url.pathname,
        error: message,
      })
    );
    return new Response(JSON.stringify({ error: 'Internal Server Error' }), {
      status: 500,
      headers: { ...corsHeaders, 'Content-Type': 'application/json' },
    });
  }
}
