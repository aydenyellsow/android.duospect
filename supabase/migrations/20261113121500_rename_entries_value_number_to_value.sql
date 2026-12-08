-- Migration: Rename entries.value_number to value

DO $$
BEGIN
    IF EXISTS (
        SELECT 1
        FROM information_schema.columns
        WHERE table_schema = 'public'
          AND table_name = 'entries'
          AND column_name = 'value_number'
    ) THEN
        ALTER TABLE public.entries RENAME COLUMN value_number TO value;
    END IF;
END $$;
