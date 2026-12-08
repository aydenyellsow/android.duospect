-- Migration: Grant DELETE on entries and actions to authenticated users

GRANT DELETE ON public.entries TO authenticated;
GRANT DELETE ON public.actions TO authenticated;
