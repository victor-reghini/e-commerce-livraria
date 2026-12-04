ALTER TABLE bundle_items
    ADD COLUMN IF NOT EXISTS fiscal_allocation_percentage NUMERIC(6, 2),
    ADD COLUMN IF NOT EXISTS fiscal_allocated_amount NUMERIC(10, 2);
