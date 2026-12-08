-- Migration 00003: Actions and Entries
-- Sets up public.actions and public.entries with indexes, constraints, RLS policies, and Data API grants.

-- 1. Actions Table
CREATE TABLE public.actions (
    id         UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    space_id   UUID NOT NULL REFERENCES public.spaces(id) ON DELETE CASCADE,
    name       TEXT NOT NULL CHECK (char_length(trim(name)) > 0),
    unit       TEXT,
    value_min  INT,
    value_max  INT,
    metadata   JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at TIMESTAMPTZ NOT NULL DEFAULT timezone('utc'::text, now()),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT timezone('utc'::text, now()),
    CONSTRAINT actions_value_range CHECK (value_max IS NULL OR value_min IS NULL OR value_max >= value_min)
);

CREATE UNIQUE INDEX actions_space_id_lower_name_idx ON public.actions (space_id, lower(name));
CREATE INDEX actions_space_id_idx ON public.actions (space_id);

-- 2. Entries Table
CREATE TABLE public.entries (
    id           UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    space_id     UUID NOT NULL REFERENCES public.spaces(id) ON DELETE CASCADE,
    action_id    UUID NOT NULL REFERENCES public.actions(id) ON DELETE RESTRICT,
    user_id      UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    created_by   UUID NOT NULL DEFAULT auth.uid(),
    mode         public.entry_mode NOT NULL,
    value_number NUMERIC NOT NULL DEFAULT 0,
    body         TEXT,
    start_time   TIMESTAMPTZ NOT NULL,
    end_time     TIMESTAMPTZ NOT NULL,
    metadata     JSONB NOT NULL DEFAULT '{}'::jsonb,
    created_at   TIMESTAMPTZ NOT NULL DEFAULT timezone('utc'::text, now()),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT timezone('utc'::text, now()),
    CONSTRAINT entries_end_after_start CHECK (end_time > start_time)
);

CREATE INDEX entries_space_id_start_time_idx ON public.entries (space_id, start_time);
CREATE INDEX entries_user_id_start_time_idx ON public.entries (user_id, start_time);
CREATE INDEX entries_action_id_start_time_idx ON public.entries (action_id, start_time);

-- 3. Enable RLS
ALTER TABLE public.actions ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.entries ENABLE ROW LEVEL SECURITY;

-- 4. RLS Policies: Actions
CREATE POLICY "Actions are viewable by space members"
ON public.actions
FOR SELECT
TO authenticated
USING (public.is_space_member(space_id));

CREATE POLICY "Space members can create actions"
ON public.actions
FOR INSERT
TO authenticated
WITH CHECK (public.is_space_member(space_id));

CREATE POLICY "Space members can update actions"
ON public.actions
FOR UPDATE
TO authenticated
USING (public.is_space_member(space_id))
WITH CHECK (public.is_space_member(space_id));

-- 5. RLS Policies: Entries
CREATE POLICY "Entries are viewable by space members"
ON public.entries
FOR SELECT
TO authenticated
USING (public.is_space_member(space_id));

CREATE POLICY "Space members can create entries"
ON public.entries
FOR INSERT
TO authenticated
WITH CHECK (public.is_space_member(space_id));

CREATE POLICY "Space members can update entries"
ON public.entries
FOR UPDATE
TO authenticated
USING (public.is_space_member(space_id))
WITH CHECK (public.is_space_member(space_id));

-- 6. Revoke DELETE permissions
REVOKE DELETE ON public.actions FROM authenticated, anon;
REVOKE DELETE ON public.entries FROM authenticated, anon;

-- 7. Data API Grants
GRANT SELECT, INSERT, UPDATE ON public.actions TO authenticated;
GRANT SELECT, INSERT, UPDATE ON public.entries TO authenticated;
