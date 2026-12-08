import { createClient, SupabaseClient } from '@supabase/supabase-js';
import { Database } from './types/database';

export interface AuthContext {
  client: SupabaseClient<Database>;
  userId: string;
}

export function buildUserSupabaseClient(
  env: Env,
  accessToken: string
): SupabaseClient<Database> {
  return createClient<Database>(env.SUPABASE_URL, env.SUPABASE_ANON_KEY, {
    auth: {
      persistSession: false,
      autoRefreshToken: false,
    },
    global: {
      headers: {
        Authorization: `Bearer ${accessToken}`,
      },
    },
  });
}

export async function createAuthenticatedClient(
  authHeader: string | null,
  env: Env
): Promise<AuthContext> {
  if (!authHeader || !authHeader.startsWith('Bearer ')) {
    throw new Error('Unauthorized: Missing or invalid Authorization header');
  }

  const rawToken = authHeader.slice(7).trim();
  if (!rawToken) {
    throw new Error('Unauthorized: Empty token');
  }

  const supabase = buildUserSupabaseClient(env, rawToken);
  const { data, error } = await supabase.auth.getClaims(rawToken);
  const userId = data?.claims?.sub;

  if (error || !userId) {
    throw new Error(
      `Unauthorized: Invalid or expired token (${error?.message || 'Verification failed'})`
    );
  }

  return {
    client: supabase,
    userId,
  };
}
