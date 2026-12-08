-- Migration: Add optional label column to entries and rename entries_md to entry_md

-- 1. Add label column to entries
ALTER TABLE public.entries
  ADD COLUMN IF NOT EXISTS label TEXT;

-- Add idempotent length constraint on label
DO $$
BEGIN
  IF NOT EXISTS (
    SELECT 1
    FROM pg_constraint
    WHERE conname = 'entries_label_max_length'
      AND conrelid = 'public.entries'::regclass
  ) THEN
    ALTER TABLE public.entries
      ADD CONSTRAINT entries_label_max_length CHECK (label IS NULL OR char_length(label) <= 200);
  END IF;
END $$;

-- 2. Rename entries_md to entry_md
DO $$
BEGIN
  IF EXISTS (
    SELECT 1
    FROM information_schema.columns
    WHERE table_schema = 'public'
      AND table_name = 'entries'
      AND column_name = 'entries_md'
  ) THEN
    ALTER TABLE public.entries RENAME COLUMN entries_md TO entry_md;
  END IF;
END $$;
