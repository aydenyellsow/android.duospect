import { SupabaseClient } from '@supabase/supabase-js';
import { Database } from '../types/database';
import { AppError, throwSupabaseError } from './errors';

export async function listSpaces(supabase: SupabaseClient<Database>) {
  const { data, error } = await supabase
    .from('spaces')
    .select('id, name, invite_code, space_md, created_at, updated_at')
    .order('created_at', { ascending: false });

  if (error) {
    throwSupabaseError('Failed to list spaces', error);
  }
  return data;
}

export async function getSpace(supabase: SupabaseClient<Database>, spaceId: string) {
  const { data, error } = await supabase
    .from('spaces')
    .select('id, name, invite_code, space_md, created_at, updated_at')
    .eq('id', spaceId)
    .single();

  if (error) {
    throwSupabaseError('Failed to get space', error);
  }
  return data;
}

export interface UpdateSpaceParams {
  name?: string;
  space_md?: string;
}

export async function updateSpace(
  supabase: SupabaseClient<Database>,
  spaceId: string,
  params: UpdateSpaceParams
) {
  const updatePayload: Record<string, any> = {};
  if (params.name !== undefined) updatePayload.name = params.name.trim();
  if (params.space_md !== undefined) updatePayload.space_md = params.space_md;

  if (Object.keys(updatePayload).length === 0) {
    throw new AppError(400, 'No fields provided to update');
  }

  updatePayload.updated_at = new Date().toISOString();

  const { data, error } = await supabase
    .from('spaces')
    .update(updatePayload as any)
    .eq('id', spaceId)
    .select('id, name, invite_code, space_md, created_at, updated_at')
    .single();

  if (error) {
    throwSupabaseError('Failed to update space', error);
  }
  return data;
}

export async function createSpace(supabase: SupabaseClient<Database>, name: string) {
  const { data, error } = await supabase.rpc('create_space', { p_name: name });

  if (error) {
    throwSupabaseError('Failed to create space', error);
  }
  return data;
}

export async function joinSpace(supabase: SupabaseClient<Database>, inviteCode: string) {
  const { data, error } = await supabase.rpc('join_space', { p_invite_code: inviteCode });

  if (error) {
    throwSupabaseError('Failed to join space', error);
  }
  return data;
}

export async function leaveSpace(supabase: SupabaseClient<Database>, spaceId: string) {
  const { error } = await supabase.rpc('leave_space', { p_space_id: spaceId });

  if (error) {
    throwSupabaseError('Failed to leave space', error);
  }
  return { success: true, message: `Successfully left space ${spaceId}` };
}
