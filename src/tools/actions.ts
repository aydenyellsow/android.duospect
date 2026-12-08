import { SupabaseClient } from '@supabase/supabase-js';
import { Database } from '../types/database';
import { AppError, throwSupabaseError } from './errors';

export async function listActions(supabase: SupabaseClient<Database>, spaceId: string) {
  const { data, error } = await supabase
    .from('actions')
    .select('id, space_id, name, unit, action_md, metadata, created_at')
    .eq('space_id', spaceId)
    .order('name', { ascending: true });

  if (error) {
    throwSupabaseError('Failed to list actions', error);
  }
  return data;
}

export interface CreateActionParams {
  space_id: string;
  name: string;
  unit?: string | null;
  action_md?: string;
  metadata?: Record<string, any>;
}

export async function createAction(
  supabase: SupabaseClient<Database>,
  params: CreateActionParams
) {
  const { data, error } = await supabase
    .from('actions')
    .insert({
      space_id: params.space_id,
      name: params.name.trim(),
      unit: params.unit ?? null,
      action_md: params.action_md ?? '',
      metadata: (params.metadata as any) ?? {},
    })
    .select()
    .single();

  if (error) {
    throwSupabaseError('Failed to create action', error);
  }
  return data;
}

export interface UpdateActionParams {
  action_id: string;
  name?: string;
  unit?: string | null;
  action_md?: string;
  metadata?: Record<string, any>;
}

export async function updateAction(
  supabase: SupabaseClient<Database>,
  params: UpdateActionParams
) {
  const updatePayload: Record<string, any> = {};
  if (params.name !== undefined) updatePayload.name = params.name.trim();
  if (params.unit !== undefined) updatePayload.unit = params.unit;
  if (params.action_md !== undefined) updatePayload.action_md = params.action_md;
  if (params.metadata !== undefined) updatePayload.metadata = params.metadata;

  if (Object.keys(updatePayload).length === 0) {
    throw new AppError(400, 'No fields provided to update');
  }

  const { data, error } = await supabase
    .from('actions')
    .update(updatePayload as any)
    .eq('id', params.action_id)
    .select('id, space_id, name, unit, action_md, metadata, created_at')
    .single();

  if (error) {
    throwSupabaseError('Failed to update action', error);
  }
  return data;
}

export async function deleteAction(
  supabase: SupabaseClient<Database>,
  actionId: string
) {
  // Check if any entries exist under this action
  const { data: entries, error: countError } = await supabase
    .from('entries')
    .select('id')
    .eq('action_id', actionId)
    .limit(1);

  if (countError) {
    throwSupabaseError('Failed to check existing entries for action', countError);
  }

  if (entries && entries.length > 0) {
    throw new AppError(409, 'Cannot delete action: entries are linked to this action');
  }

  const { data, error } = await supabase
    .from('actions')
    .delete()
    .eq('id', actionId)
    .select('id');

  if (error) {
    throwSupabaseError('Failed to delete action', error);
  }

  if (!data || data.length === 0) {
    throw new AppError(404, `Action ${actionId} not found or you do not have permission to delete it`);
  }

  return { success: true, message: `Action ${actionId} deleted successfully`, id: actionId };
}
