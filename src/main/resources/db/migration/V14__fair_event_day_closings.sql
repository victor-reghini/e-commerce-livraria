-- ==============================================================================
-- V14__fair_event_day_closings.sql
-- Fechamento do dia em eventos: conferência diária de pagamentos e estoque.
-- Cada linha é a foto de um fechamento. Reabrir não apaga nem altera a foto: só marca
-- quem reabriu, quando e por quê; o novo fechamento do mesmo dia é outra linha.
-- ==============================================================================

SET LOCAL app.bypass_rls = 'true';

CREATE TABLE IF NOT EXISTS fair_event_day_closings (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    event_id UUID NOT NULL REFERENCES fair_events(id) ON DELETE CASCADE,
    closing_date DATE NOT NULL, -- dia no fuso America/Sao_Paulo
    status VARCHAR(32) NOT NULL,
    sales_count INT NOT NULL,
    cancelled_count INT NOT NULL,
    expected_total NUMERIC(15, 2) NOT NULL,
    counted_total NUMERIC(15, 2) NOT NULL,
    difference_total NUMERIC(15, 2) NOT NULL,
    items_with_difference INT NOT NULL,
    payments_json JSONB NOT NULL,
    items_json JSONB NOT NULL,
    justification VARCHAR(1000),
    notes VARCHAR(1000),
    closed_by UUID NOT NULL,
    closed_by_name VARCHAR(255) NOT NULL,
    closed_at TIMESTAMP WITH TIME ZONE NOT NULL,
    reopened_by UUID,
    reopened_by_name VARCHAR(255),
    reopened_at TIMESTAMP WITH TIME ZONE,
    reopen_reason VARCHAR(1000)
);

CREATE INDEX IF NOT EXISTS idx_fair_event_day_closings_tenant_id ON fair_event_day_closings(tenant_id);
CREATE INDEX IF NOT EXISTS idx_fair_event_day_closings_event_id ON fair_event_day_closings(event_id, closing_date);
-- No máximo um fechamento valendo por dia
CREATE UNIQUE INDEX IF NOT EXISTS uk_fair_event_day_closings_active
    ON fair_event_day_closings(event_id, closing_date) WHERE reopened_at IS NULL;

ALTER TABLE fair_event_day_closings ENABLE ROW LEVEL SECURITY;
ALTER TABLE fair_event_day_closings FORCE ROW LEVEL SECURITY;

CREATE POLICY fair_event_day_closings_tenant_isolation_policy ON fair_event_day_closings
    AS PERMISSIVE FOR ALL
    USING (is_bypass_rls() OR tenant_id = current_app_tenant())
    WITH CHECK (is_bypass_rls() OR tenant_id = current_app_tenant());

-- Foto imutável: a única alteração aceita é registrar a reabertura, uma única vez
CREATE OR REPLACE FUNCTION protect_fair_event_day_closing() RETURNS trigger AS $$
BEGIN
    IF OLD.reopened_at IS NOT NULL
       OR (to_jsonb(NEW) - ARRAY['reopened_by', 'reopened_by_name', 'reopened_at', 'reopen_reason'])
          IS DISTINCT FROM
          (to_jsonb(OLD) - ARRAY['reopened_by', 'reopened_by_name', 'reopened_at', 'reopen_reason']) THEN
        RAISE EXCEPTION 'Fechamento do dia não pode ser alterado (%).', OLD.id;
    END IF;
    RETURN NEW;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER trg_protect_fair_event_day_closing
    BEFORE UPDATE ON fair_event_day_closings
    FOR EACH ROW EXECUTE FUNCTION protect_fair_event_day_closing();
