-- Migration: Harden trigger functions (pin search_path and revoke RPC execute on handle_new_user)

-- 1. Pin search_path on trigger functions to prevent role-mutable search_path (lint 0011)
ALTER FUNCTION public.handle_updated_at() SET search_path = public;
ALTER FUNCTION public.validate_action() SET search_path = public;
ALTER FUNCTION public.validate_entry() SET search_path = public;

-- 2. Revoke direct Data API RPC execution on signup trigger function (lints 0028/0029)
REVOKE EXECUTE ON FUNCTION public.handle_new_user() FROM PUBLIC, anon, authenticated;
