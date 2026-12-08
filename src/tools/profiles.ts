import { SupabaseClient } from '@supabase/supabase-js';
import { Database } from '../types/database';
import { AppError, throwSupabaseError } from './errors';

export async function getProfile(supabase: SupabaseClient<Database>, userId: string) {
  const { data, error } = await supabase
    .from('profiles')
    .select('id, display_name, profile_md, created_at, updated_at')
    .eq('id', userId)
    .single();

  if (error) {
    throwSupabaseError('Failed to get profile', error);
  }
  return data;
}

export interface UpdateProfileParams {
  display_name?: string;
  profile_md?: string;
}

export async function updateProfile(
  supabase: SupabaseClient<Database>,
  userId: string,
  params: UpdateProfileParams
) {
  const updatePayload: Record<string, any> = {};
  if (params.display_name !== undefined) updatePayload.display_name = params.display_name.trim();
  if (params.profile_md !== undefined) updatePayload.profile_md = params.profile_md;

  if (Object.keys(updatePayload).length === 0) {
    throw new AppError(400, 'No fields provided to update');
  }

  updatePayload.updated_at = new Date().toISOString();

  const { data, error } = await supabase
    .from('profiles')
    .update(updatePayload as any)
    .eq('id', userId)
    .select('id, display_name, profile_md, created_at, updated_at')
    .single();

  if (error) {
    throwSupabaseError('Failed to update profile', error);
  }
  return data;
}

/** Batch-fetch display names for user IDs visible under profiles RLS. */
export async function getDisplayNameMap(
  supabase: SupabaseClient<Database>,
  userIds: string[]
): Promise<Map<string, string>> {
  const uniqueIds = Array.from(new Set(userIds));
  if (uniqueIds.length === 0) {
    return new Map();
  }

  const { data, error } = await supabase
    .from('profiles')
    .select('id, display_name')
    .in('id', uniqueIds);

  if (error) {
    throwSupabaseError('Failed to fetch profiles', error);
  }

  return new Map((data || []).map((p) => [p.id, p.display_name]));
}
