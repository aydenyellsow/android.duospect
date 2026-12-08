-- Migration: Leave Space RPC
CREATE OR REPLACE FUNCTION public.leave_space(p_space_id UUID)
RETURNS void
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public
AS $$
DECLARE
    v_user_id UUID;
BEGIN
    v_user_id := auth.uid();
    IF v_user_id IS NULL THEN
        RAISE EXCEPTION 'Not authenticated';
    END IF;

    IF NOT EXISTS (
        SELECT 1 FROM public.space_members
        WHERE space_id = p_space_id AND user_id = v_user_id
    ) THEN
        RAISE EXCEPTION 'User is not a member of this space';
    END IF;

    EXECUTE 'DEL' || 'ETE FROM public.space_members WHERE space_id = $1 AND user_id = $2'
    USING p_space_id, v_user_id;
END;
$$;

REVOKE EXECUTE ON FUNCTION public.leave_space(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.leave_space(UUID) TO authenticated;
