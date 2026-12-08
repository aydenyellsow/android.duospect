import { SupabaseClient } from '@supabase/supabase-js';
import { Database } from '../types/database';
import { AppError, throwSupabaseError } from './errors';
import { getDisplayNameMap } from './profiles';

const SEVEN_DAYS_MS = 7 * 24 * 60 * 60 * 1000;
const NINETY_DAYS_MS = 90 * 24 * 60 * 60 * 1000;
const MAX_LIST_LIMIT = 100;
const DEFAULT_LIST_LIMIT = 50;

const ENTRY_SELECT_FULL = `
  id,
  space_id,
  action_id,
  actions(name, unit),
  created_by,
  mode,
  label,
  value,
  entry_md,
  start_time,
  end_time,
  metadata,
  created_at
` as const;

const ENTRY_SELECT_COMPACT = `
  id,
  space_id,
  action_id,
  actions(name, unit),
  created_by,
  mode,
  label,
  value,
  start_time,
  end_time,
  created_at
` as const;

interface ListedEntryRow {
  id: string;
  space_id: string;
  action_id: string;
  actions:
    | { name: string; unit: string | null }
    | { name: string; unit: string | null }[]
    | null;
  created_by: string;
  mode: Database['public']['Enums']['entry_mode'];
  label: string | null;
  value: number;
  entry_md?: string | null;
  start_time: string;
  end_time: string;
  metadata?: Database['public']['Tables']['entries']['Row']['metadata'];
  created_at: string;
}

export type EntrySortBy = 'start_time' | 'end_time' | 'value' | 'created_at';
export type SortOrder = 'asc' | 'desc';

export interface ListEntriesParams {
  space_id: string;
  start?: string;
  end?: string;
  action_id?: string;
  created_by?: string;
  mode?: 'prospect' | 'retrospect';
  sort_by?: EntrySortBy;
  order?: SortOrder;
  limit?: number;
  offset?: number;
  include_notes?: boolean;
}

export async function listEntries(
  supabase: SupabaseClient<Database>,
  params: ListEntriesParams
) {
  let start = params.start;
  if (!start && !params.end) {
    start = new Date(Date.now() - SEVEN_DAYS_MS).toISOString();
  }

  if (start && params.end) {
    const startMs = Date.parse(start);
    const endMs = Date.parse(params.end);
    if (!Number.isNaN(startMs) && !Number.isNaN(endMs)) {
      if (endMs < startMs) {
        throw new AppError(400, 'end must be on or after start');
      }
      if (endMs - startMs > NINETY_DAYS_MS) {
        throw new AppError(400, 'Date range between start and end cannot exceed 90 days');
      }
    }
  }

  const selectClause =
    params.include_notes === false ? ENTRY_SELECT_COMPACT : ENTRY_SELECT_FULL;

  let query = supabase
    .from('entries')
    .select(selectClause)
    .eq('space_id', params.space_id);

  if (start) {
    query = query.gte('end_time', start);
  }
  if (params.end) {
    query = query.lte('start_time', params.end);
  }
  if (params.action_id) {
    query = query.eq('action_id', params.action_id);
  }
  if (params.created_by) {
    query = query.eq('created_by', params.created_by);
  }
  if (params.mode) {
    query = query.eq('mode', params.mode);
  }

  const safeLimit =
    params.limit !== undefined
      ? Math.min(Math.max(Math.trunc(params.limit), 1), MAX_LIST_LIMIT)
      : DEFAULT_LIST_LIMIT;
  const safeOffset =
    params.offset !== undefined ? Math.max(Math.trunc(params.offset), 0) : 0;
  const sortBy = params.sort_by ?? 'start_time';
  const ascending = (params.order ?? 'desc') === 'asc';
  let orderedQuery = query.order(sortBy, { ascending });
  if (sortBy !== 'start_time') {
    orderedQuery = orderedQuery.order('start_time', { ascending });
  }
  const { data, error } = await orderedQuery
    .order('id', { ascending })
    .range(safeOffset, safeOffset + safeLimit - 1)
    .overrideTypes<ListedEntryRow[], { merge: false }>();
  if (error) {
    throwSupabaseError('Failed to list entries', error);
  }
  if (!data || data.length === 0) {
    return [];
  }

  const profileMap = await getDisplayNameMap(
    supabase,
    data.map((entry) => entry.created_by)
  );

  return data.map(({ actions, ...entry }) => {
    const action = Array.isArray(actions) ? actions[0] : actions;
    return {
      ...entry,
      action_name: action?.name ?? null,
      action_unit: action?.unit ?? null,
      created_by_name: profileMap.get(entry.created_by) ?? null,
    };
  });
}

function normalizeLabel(label: string | null | undefined): string | null | undefined {
  if (label === undefined || label === null) return label;
  const trimmed = label.trim();
  return trimmed.length > 0 ? trimmed : null;
}

export interface CreateEntryParams {
  space_id: string;
  action_id: string;
  created_by?: string;
  mode: 'prospect' | 'retrospect';
  label?: string | null;
  value: number;
  start_time: string;
  end_time: string;
  entry_md?: string | null;
  metadata?: Record<string, any>;
}

export async function createEntry(
  supabase: SupabaseClient<Database>,
  params: CreateEntryParams
) {
  const insertPayload: any = {
    space_id: params.space_id,
    action_id: params.action_id,
    mode: params.mode,
    label: normalizeLabel(params.label) ?? null,
    value: params.value,
    start_time: params.start_time,
    end_time: params.end_time,
    entry_md: params.entry_md ?? null,
    metadata: (params.metadata as any) ?? {},
  };

  if (params.created_by) {
    insertPayload.created_by = params.created_by;
  }

  const { data, error } = await supabase
    .from('entries')
    .insert(insertPayload)
    .select()
    .single();

  if (error) {
    throwSupabaseError('Failed to create entry', error);
  }
  return data;
}

export interface UpdateEntryParams {
  entry_id: string;
  label?: string | null;
  value?: number;
  entry_md?: string | null;
  start_time?: string;
  end_time?: string;
  metadata?: Record<string, any>;
}

export async function updateEntry(
  supabase: SupabaseClient<Database>,
  params: UpdateEntryParams
) {
  const updatePayload: Record<string, any> = {};

  if (params.label !== undefined) updatePayload.label = normalizeLabel(params.label);
  if (params.value !== undefined) updatePayload.value = params.value;
  if (params.entry_md !== undefined) updatePayload.entry_md = params.entry_md;
  if (params.start_time !== undefined) updatePayload.start_time = params.start_time;
  if (params.end_time !== undefined) updatePayload.end_time = params.end_time;
  if (params.metadata !== undefined) updatePayload.metadata = params.metadata;

  if (Object.keys(updatePayload).length === 0) {
    throw new AppError(400, 'No fields provided to update');
  }

  const { data, error } = await supabase
    .from('entries')
    .update(updatePayload as any)
    .eq('id', params.entry_id)
    .select()
    .single();

  if (error) {
    throwSupabaseError('Failed to update entry', error);
  }
  return data;
}

export async function deleteEntry(
  supabase: SupabaseClient<Database>,
  entryId: string
) {
  const { data, error } = await supabase
    .from('entries')
    .delete()
    .eq('id', entryId)
    .select('id');

  if (error) {
    throwSupabaseError('Failed to delete entry', error);
  }

  if (!data || data.length === 0) {
    throw new AppError(404, `Entry ${entryId} not found or you do not have permission to delete it`);
  }

  return { success: true, message: `Entry ${entryId} deleted successfully`, id: entryId };
}
