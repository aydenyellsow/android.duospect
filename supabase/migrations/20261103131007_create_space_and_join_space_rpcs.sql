-- Migration 00005a: Space Creation and Join RPCs

-- 1. Create Space RPC
CREATE OR REPLACE FUNCTION public.create_space(p_name TEXT)
RETURNS public.spaces
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_user_id UUID;
    v_space public.spaces%ROWTYPE;
    v_invite_code TEXT;
    v_tries INT := 0;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Not authenticated';
    END IF;

    IF trim(p_name) IS NULL OR char_length(trim(p_name)) = 0 THEN
        RAISE EXCEPTION 'Space name cannot be empty';
    END IF;

    -- Generate random 8-character alphanumeric invite code (loop until unique)
    LOOP
        v_invite_code := lower(substr(md5(random()::text || clock_timestamp()::text), 1, 8));
        EXIT WHEN NOT EXISTS (SELECT 1 FROM public.spaces WHERE invite_code = v_invite_code);
        v_tries := v_tries + 1;
        IF v_tries > 10 THEN
            RAISE EXCEPTION 'Failed to generate unique invite code';
        END IF;
    END LOOP;

    -- Insert space
    INSERT INTO public.spaces (name, invite_code)
    VALUES (trim(p_name), v_invite_code)
    RETURNING * INTO v_space;

    -- Add creator as member
    INSERT INTO public.space_members (space_id, user_id)
    VALUES (v_space.id, v_user_id);

    RETURN v_space;
END;
$$;

-- 2. Join Space RPC
CREATE OR REPLACE FUNCTION public.join_space(p_invite_code TEXT)
RETURNS public.spaces
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_user_id UUID;
    v_space public.spaces%ROWTYPE;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Not authenticated';
    END IF;

    IF trim(p_invite_code) IS NULL OR char_length(trim(p_invite_code)) = 0 THEN
        RAISE EXCEPTION 'Invite code cannot be empty';
    END IF;

    -- Find space by invite code (case-insensitive)
    SELECT * INTO v_space
    FROM public.spaces
    WHERE lower(invite_code) = lower(trim(p_invite_code));

    IF NOT FOUND THEN
        RAISE EXCEPTION 'Space not found with invite code %', p_invite_code;
    END IF;

    -- Verify user isn't already a member
    IF EXISTS (
        SELECT 1 FROM public.space_members
        WHERE space_id = v_space.id AND user_id = v_user_id
    ) THEN
        RAISE EXCEPTION 'User is already a member of space %', v_space.name;
    END IF;

    -- Insert membership
    INSERT INTO public.space_members (space_id, user_id)
    VALUES (v_space.id, v_user_id);

    RETURN v_space;
END;
$$;

REVOKE EXECUTE ON FUNCTION public.create_space(TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.create_space(TEXT) TO authenticated;

REVOKE EXECUTE ON FUNCTION public.join_space(TEXT) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.join_space(TEXT) TO authenticated;
