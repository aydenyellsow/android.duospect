-- Migration 00004: Triggers
-- Sets up timestamp maintenance, action validation, entry validation, and signup provisioning.

-- 1. Timestamp Maintenance Trigger Function
CREATE OR REPLACE FUNCTION public.handle_updated_at()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    NEW.updated_at = timezone('utc'::text, now());
    RETURN NEW;
END;
$$;

CREATE TRIGGER set_profiles_updated_at
    BEFORE UPDATE ON public.profiles
    FOR EACH ROW
    EXECUTE FUNCTION public.handle_updated_at();

CREATE TRIGGER set_spaces_updated_at
    BEFORE UPDATE ON public.spaces
    FOR EACH ROW
    EXECUTE FUNCTION public.handle_updated_at();

CREATE TRIGGER set_actions_updated_at
    BEFORE UPDATE ON public.actions
    FOR EACH ROW
    EXECUTE FUNCTION public.handle_updated_at();

CREATE TRIGGER set_entries_updated_at
    BEFORE UPDATE ON public.entries
    FOR EACH ROW
    EXECUTE FUNCTION public.handle_updated_at();

-- 2. Action Validation Trigger Function
CREATE OR REPLACE FUNCTION public.validate_action()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
BEGIN
    -- Block space_id changes
    IF OLD.space_id IS DISTINCT FROM NEW.space_id THEN
        RAISE EXCEPTION 'Cannot change space_id of an action';
    END IF;

    -- Block unit, value_min, value_max changes if entries exist under this action
    IF (OLD.unit IS DISTINCT FROM NEW.unit) OR
       (OLD.value_min IS DISTINCT FROM NEW.value_min) OR
       (OLD.value_max IS DISTINCT FROM NEW.value_max) THEN
        IF EXISTS (SELECT 1 FROM public.entries WHERE action_id = OLD.id) THEN
            RAISE EXCEPTION 'Cannot modify unit, value_min, or value_max of an action that already has entries';
        END IF;
    END IF;

    RETURN NEW;
END;
$$;

CREATE TRIGGER validate_action_update
    BEFORE UPDATE ON public.actions
    FOR EACH ROW
    EXECUTE FUNCTION public.validate_action();

-- 3. Entry Validation Trigger Function
CREATE OR REPLACE FUNCTION public.validate_entry()
RETURNS TRIGGER
LANGUAGE plpgsql
AS $$
DECLARE
    v_action public.actions%ROWTYPE;
BEGIN
    -- Retrieve the referenced action
    SELECT * INTO v_action
    FROM public.actions
    WHERE id = NEW.action_id;

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Action with id % not found', NEW.action_id;
    END IF;

    -- Verify action's space_id matches entry's space_id
    IF v_action.space_id IS DISTINCT FROM NEW.space_id THEN
        RAISE EXCEPTION 'Entry space_id does not match action space_id';
    END IF;

    -- Verify user_id is a member of the space
    IF NOT EXISTS (
        SELECT 1 FROM public.space_members
        WHERE space_id = NEW.space_id AND user_id = NEW.user_id
    ) THEN
        RAISE EXCEPTION 'Target user % is not a member of space %', NEW.user_id, NEW.space_id;
    END IF;

    -- Verify created_by is a member of the space
    IF NOT EXISTS (
        SELECT 1 FROM public.space_members
        WHERE space_id = NEW.space_id AND user_id = NEW.created_by
    ) THEN
        RAISE EXCEPTION 'Creator % is not a member of space %', NEW.created_by, NEW.space_id;
    END IF;

    -- Validate value_number against action min/max bounds if specified
    IF v_action.value_min IS NOT NULL AND NEW.value_number < v_action.value_min THEN
        RAISE EXCEPTION 'value_number % is below minimum % for this action', NEW.value_number, v_action.value_min;
    END IF;

    IF v_action.value_max IS NOT NULL AND NEW.value_number > v_action.value_max THEN
        RAISE EXCEPTION 'value_number % is above maximum % for this action', NEW.value_number, v_action.value_max;
    END IF;

    -- On UPDATE: prevent modifying immutable properties
    IF TG_OP = 'UPDATE' THEN
        IF OLD.space_id IS DISTINCT FROM NEW.space_id THEN
            RAISE EXCEPTION 'Cannot change space_id of an entry';
        END IF;
        IF OLD.action_id IS DISTINCT FROM NEW.action_id THEN
            RAISE EXCEPTION 'Cannot change action_id of an entry';
        END IF;
        IF OLD.user_id IS DISTINCT FROM NEW.user_id THEN
            RAISE EXCEPTION 'Cannot change user_id of an entry';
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
$$;

CREATE TRIGGER validate_entry_before_save
    BEFORE INSERT OR UPDATE ON public.entries
    FOR EACH ROW
    EXECUTE FUNCTION public.validate_entry();

-- 4. Signup Provisioning Trigger Function (auth.users)
CREATE OR REPLACE FUNCTION public.handle_new_user()
RETURNS TRIGGER
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_display_name TEXT;
BEGIN
    v_display_name := COALESCE(
        TRIM(NEW.raw_user_meta_data->>'display_name'),
        NULLIF(TRIM(SPLIT_PART(NEW.email, '@', 1)), ''),
        'User'
    );

    INSERT INTO public.profiles (id, display_name)
    VALUES (NEW.id, v_display_name)
    ON CONFLICT (id) DO NOTHING;

    RETURN NEW;
END;
$$;

CREATE TRIGGER on_auth_user_created
    AFTER INSERT ON auth.users
    FOR EACH ROW
    EXECUTE FUNCTION public.handle_new_user();
