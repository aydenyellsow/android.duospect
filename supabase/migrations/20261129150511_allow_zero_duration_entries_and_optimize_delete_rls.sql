-- 1. Allow zero-duration instant logs on public.entries (end_time >= start_time)
ALTER TABLE public.entries DROP CONSTRAINT IF EXISTS entries_end_after_start;

DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1
    FROM pg_constraint
    WHERE conname = 'entries_end_after_start'
      AND conrelid = 'public.entries'::regclass
  ) THEN
    ALTER TABLE public.entries
      ADD CONSTRAINT entries_end_after_start CHECK (end_time >= start_time);
  END IF;
END $$;

-- 2. Cache auth.uid() per statement in entries DELETE RLS policy (fixes auth_rls_initplan)
DROP POLICY IF EXISTS "Users can delete their own entries" ON public.entries;

CREATE POLICY "Users can delete their own entries"
ON public.entries
FOR DELETE
TO authenticated
USING (
  public.is_space_member(space_id)
  AND created_by = (SELECT auth.uid())
);
