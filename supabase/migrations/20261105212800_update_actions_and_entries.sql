-- Migration: update_actions_and_entries_remove_bounds_updated_at_and_user_id
-- 1. Removes value_min, value_max from actions
-- 2. Removes updated_at from actions and entries
-- 3. Removes user_id from entries (created_by is the sole author/subject)
-- 4. Adds DELETE policies for entries (creator-only) and actions (no linked entries)

-- 1. Remove updated_at triggers from actions and entries
DROP TRIGGER IF EXISTS set_actions_updated_at ON public.actions;
DROP TRIGGER IF EXISTS set_entries_updated_at ON public.entries;

-- 2. Update validate_action() to remove value_min and value_max checks
CREATE OR REPLACE FUNCTION public.validate_action()
RETURNS trigger
LANGUAGE plpgsql
AS $function$
BEGIN
    IF OLD.space_id IS DISTINCT FROM NEW.space_id THEN
        RAISE EXCEPTION 'Cannot change space_id of an action';
    END IF;

    IF (OLD.unit IS DISTINCT FROM NEW.unit) THEN
        IF EXISTS (SELECT 1 FROM public.entries WHERE action_id = OLD.id) THEN
            RAISE EXCEPTION 'Cannot modify unit of an action that already has entries';
        END IF;
    END IF;

    RETURN NEW;
END;
$function$;

-- 3. Update validate_entry() to remove value_min, value_max, and user_id checks
CREATE OR REPLACE FUNCTION public.validate_entry()
RETURNS trigger
LANGUAGE plpgsql
AS $function$
DECLARE
    v_action public.actions%ROWTYPE;
BEGIN
    SELECT * INTO v_action
    FROM public.actions
    WHERE id = NEW.action_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Action with id % not found', NEW.action_id;
    END IF;

    IF v_action.space_id IS DISTINCT FROM NEW.space_id THEN
        RAISE EXCEPTION 'Entry space_id does not match action space_id';
    END IF;

    -- Verify created_by is a member of the space
    IF NOT EXISTS (
        SELECT 1 FROM public.space_members
        WHERE space_id = NEW.space_id AND user_id = NEW.created_by
    ) THEN
        RAISE EXCEPTION 'Creator % is not a member of space %', NEW.created_by, NEW.space_id;
    END IF;

    IF TG_OP = 'UPDATE' THEN
        IF OLD.space_id IS DISTINCT FROM NEW.space_id THEN
            RAISE EXCEPTION 'Cannot change space_id of an entry';
        END IF;
        IF OLD.action_id IS DISTINCT FROM NEW.action_id THEN
            RAISE EXCEPTION 'Cannot change action_id of an entry';
        END IF;
        IF OLD.created_by IS DISTINCT FROM NEW.created_by THEN
            RAISE EXCEPTION 'Cannot change created_by of an entry';
        END IF;
        IF OLD.mode IS DISTINCT FROM NEW.mode THEN
            RAISE EXCEPTION 'Cannot change mode of an entry';
        END IF;
    END IF;

    RETURN NEW;
END;
$function$;

-- 4. Drop check constraint on actions
ALTER TABLE public.actions DROP CONSTRAINT IF EXISTS actions_value_range;

-- 5. Drop old policies and indexes on entries BEFORE dropping columns
DROP POLICY IF EXISTS "Users can delete their own entries" ON public.entries;
DROP INDEX IF EXISTS public.entries_user_id_start_time_idx;

-- 6. Drop columns
ALTER TABLE public.actions
  DROP COLUMN IF EXISTS value_min,
  DROP COLUMN IF EXISTS value_max,
  DROP COLUMN IF EXISTS updated_at;

ALTER TABLE public.entries
  DROP COLUMN IF EXISTS updated_at,
  DROP COLUMN IF EXISTS user_id;

-- 7. Add index on entries(created_by, start_time)
CREATE INDEX IF NOT EXISTS entries_created_by_start_time_idx ON public.entries (created_by, start_time);

-- 8. Add new creator-only DELETE policy for entries
CREATE POLICY "Users can delete their own entries"
ON public.entries
FOR DELETE
TO authenticated
USING (
  is_space_member(space_id)
  AND created_by = auth.uid()
);

-- 9. Add DELETE policy for actions (hard delete allowed only if no entries are linked)
DROP POLICY IF EXISTS "Space members can delete actions with no entries" ON public.actions;
CREATE POLICY "Space members can delete actions with no entries"
ON public.actions
FOR DELETE
TO authenticated
USING (
  is_space_member(space_id)
  AND NOT EXISTS (
    SELECT 1 FROM public.entries
    WHERE entries.action_id = actions.id
  )
);
