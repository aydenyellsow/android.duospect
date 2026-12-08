import { SupabaseClient } from '@supabase/supabase-js';
import { Database } from '../types/database';
import { throwSupabaseError } from './errors';
import { getDisplayNameMap } from './profiles';

export async function listMembers(supabase: SupabaseClient<Database>, spaceId: string) {
  // Query space_members
  const { data: members, error: membersError } = await supabase
    .from('space_members')
    .select('space_id, user_id, joined_at')
    .eq('space_id', spaceId);

  if (membersError) {
    throwSupabaseError('Failed to list members', membersError);
  }

  if (!members || members.length === 0) {
    return [];
  }

  const profileMap = await getDisplayNameMap(
    supabase,
    members.map((m) => m.user_id)
  );

  return members.map((m) => ({
    user_id: m.user_id,
    display_name: profileMap.get(m.user_id) || 'Unknown User',
    joined_at: m.joined_at,
  }));
}

