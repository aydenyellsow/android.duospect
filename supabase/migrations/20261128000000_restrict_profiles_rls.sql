-- Migration: Restrict profiles SELECT RLS to self and shared space members
-- Replaces overly permissive USING (true) policy so profile_md is not exposed globally.

DROP POLICY IF EXISTS "Profiles are viewable by authenticated users" ON public.profiles;

CREATE POLICY "Profiles are viewable by self and space members"
ON public.profiles
FOR SELECT
TO authenticated
USING (
  (SELECT auth.uid()) = id
  OR EXISTS (
    SELECT 1
    FROM public.space_members sm
    WHERE sm.user_id = profiles.id
      AND public.is_space_member(sm.space_id)
  )
);
