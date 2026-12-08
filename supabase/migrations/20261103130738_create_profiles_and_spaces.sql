-- Migration 00002: Profiles and Spaces
-- Sets up public.profiles, public.spaces, public.space_members with RLS policies and indexes.

-- 1. Profiles Table
CREATE TABLE public.profiles (
    id           UUID PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
    display_name TEXT NOT NULL CHECK (char_length(trim(display_name)) > 0),
    created_at   TIMESTAMPTZ NOT NULL DEFAULT timezone('utc'::text, now()),
    updated_at   TIMESTAMPTZ NOT NULL DEFAULT timezone('utc'::text, now())
);

-- 2. Spaces Table
CREATE TABLE public.spaces (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name        TEXT NOT NULL CHECK (char_length(trim(name)) > 0),
    invite_code TEXT UNIQUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT timezone('utc'::text, now()),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT timezone('utc'::text, now())
);

-- 3. Space Members Table
CREATE TABLE public.space_members (
    space_id  UUID NOT NULL REFERENCES public.spaces(id) ON DELETE CASCADE,
    user_id   UUID NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    joined_at TIMESTAMPTZ NOT NULL DEFAULT timezone('utc'::text, now()),
    PRIMARY KEY (space_id, user_id)
);

CREATE INDEX space_members_user_id_idx ON public.space_members (user_id);

-- 4. Helper function: is_space_member
CREATE OR REPLACE FUNCTION public.is_space_member(p_space_id UUID)
RETURNS BOOLEAN
LANGUAGE sql
SECURITY DEFINER
SET search_path = public
STABLE
AS $$
    SELECT EXISTS (
        SELECT 1
        FROM public.space_members
        WHERE space_id = p_space_id
          AND user_id = (SELECT auth.uid())
    );
$$;

REVOKE EXECUTE ON FUNCTION public.is_space_member(UUID) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.is_space_member(UUID) TO authenticated;

-- 5. Enable RLS
ALTER TABLE public.profiles ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.spaces ENABLE ROW LEVEL SECURITY;
ALTER TABLE public.space_members ENABLE ROW LEVEL SECURITY;

-- 6. RLS Policies: Profiles
CREATE POLICY "Profiles are viewable by authenticated users"
ON public.profiles
FOR SELECT
TO authenticated
USING (true);

CREATE POLICY "Users can update their own profile"
ON public.profiles
FOR UPDATE
TO authenticated
USING ((SELECT auth.uid()) = id)
WITH CHECK ((SELECT auth.uid()) = id);

CREATE POLICY "Users can insert their own profile"
ON public.profiles
FOR INSERT
TO authenticated
WITH CHECK ((SELECT auth.uid()) = id);

-- 7. RLS Policies: Spaces
CREATE POLICY "Spaces are viewable by members"
ON public.spaces
FOR SELECT
TO authenticated
USING (public.is_space_member(id));

CREATE POLICY "Authenticated users can create spaces"
ON public.spaces
FOR INSERT
TO authenticated
WITH CHECK (true);

CREATE POLICY "Space members can update space details"
ON public.spaces
FOR UPDATE
TO authenticated
USING (public.is_space_member(id))
WITH CHECK (public.is_space_member(id));

-- 8. RLS Policies: Space Members
CREATE POLICY "Members can view members of their spaces"
ON public.space_members
FOR SELECT
TO authenticated
USING (public.is_space_member(space_id));

-- 9. Revoke DELETE permissions (no deletion policy)
REVOKE DELETE ON public.profiles FROM authenticated, anon;
REVOKE DELETE ON public.spaces FROM authenticated, anon;
REVOKE DELETE ON public.space_members FROM authenticated, anon;

-- 10. Data API Grants
GRANT SELECT, INSERT, UPDATE ON public.profiles TO authenticated;
GRANT SELECT, INSERT, UPDATE ON public.spaces TO authenticated;
GRANT SELECT ON public.space_members TO authenticated;
