-- Migration: Rename entries.body to entries_md and add action_md to actions

-- 1. Add action_md to actions
ALTER TABLE public.actions
ADD COLUMN IF NOT EXISTS action_md TEXT DEFAULT '' NOT NULL;

-- 2. Rename body to entries_md in entries
DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'entries'
          AND column_name = 'body'
    ) THEN
        ALTER TABLE public.entries RENAME COLUMN body TO entries_md;
    END IF;
END $$;
