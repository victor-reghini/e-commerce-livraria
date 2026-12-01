-- ==============================================================================
-- V9__fair_events_lifecycle.sql
-- Ciclo de Vida Completo de Eventos e Feiras (Preparação -> Ativo -> Fechamento -> Finalizado)
-- Produtos/Preços exclusivos do evento, Extravios, Conferência Financeira e Relatório
-- ==============================================================================

SET LOCAL app.bypass_rls = 'true';

-- 1. Eventos / Feiras
CREATE TABLE IF NOT EXISTS fair_events (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    origin_company_id UUID REFERENCES companies(id) ON DELETE SET NULL,
    name VARCHAR(255) NOT NULL,
    location VARCHAR(255),
    start_date DATE,
    end_date DATE,
    notes TEXT,
    status VARCHAR(24) NOT NULL DEFAULT 'PREPARACAO',
    finished_at TIMESTAMP WITH TIME ZONE,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_fair_events_tenant_company UNIQUE (tenant_id, company_id)
);

CREATE INDEX IF NOT EXISTS idx_fair_events_tenant_id ON fair_events(tenant_id);
CREATE INDEX IF NOT EXISTS idx_fair_events_status ON fair_events(tenant_id, status);

ALTER TABLE fair_events ENABLE ROW LEVEL SECURITY;
ALTER TABLE fair_events FORCE ROW LEVEL SECURITY;

CREATE POLICY fair_events_tenant_isolation_policy ON fair_events
    AS PERMISSIVE FOR ALL
    USING (is_bypass_rls() OR tenant_id = current_app_tenant())
    WITH CHECK (is_bypass_rls() OR tenant_id = current_app_tenant());

-- 2. Produtos alocados ao evento e preço exclusivo do evento
CREATE TABLE IF NOT EXISTS fair_event_products (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    event_id UUID NOT NULL REFERENCES fair_events(id) ON DELETE CASCADE,
    sku_id UUID NOT NULL REFERENCES skus(id) ON DELETE RESTRICT,
    initial_quantity INT NOT NULL DEFAULT 0,
    returned_quantity INT NOT NULL DEFAULT 0,
    event_price NUMERIC(15, 2) NOT NULL DEFAULT 0.00,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uk_fair_event_products_event_sku UNIQUE (event_id, sku_id)
);

CREATE INDEX IF NOT EXISTS idx_fair_event_products_tenant_id ON fair_event_products(tenant_id);
CREATE INDEX IF NOT EXISTS idx_fair_event_products_event_id ON fair_event_products(event_id);

ALTER TABLE fair_event_products ENABLE ROW LEVEL SECURITY;
ALTER TABLE fair_event_products FORCE ROW LEVEL SECURITY;

CREATE POLICY fair_event_products_tenant_isolation_policy ON fair_event_products
    AS PERMISSIVE FOR ALL
    USING (is_bypass_rls() OR tenant_id = current_app_tenant())
    WITH CHECK (is_bypass_rls() OR tenant_id = current_app_tenant());

-- 3. Extravios e perdas registrados no evento
CREATE TABLE IF NOT EXISTS fair_event_deviations (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    event_id UUID NOT NULL REFERENCES fair_events(id) ON DELETE CASCADE,
    sku_id UUID NOT NULL REFERENCES skus(id) ON DELETE RESTRICT,
    quantity INT NOT NULL,
    description VARCHAR(255) NOT NULL,
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_fair_event_deviations_tenant_id ON fair_event_deviations(tenant_id);
CREATE INDEX IF NOT EXISTS idx_fair_event_deviations_event_id ON fair_event_deviations(event_id);

ALTER TABLE fair_event_deviations ENABLE ROW LEVEL SECURITY;
ALTER TABLE fair_event_deviations FORCE ROW LEVEL SECURITY;

CREATE POLICY fair_event_deviations_tenant_isolation_policy ON fair_event_deviations
    AS PERMISSIVE FOR ALL
    USING (is_bypass_rls() OR tenant_id = current_app_tenant())
    WITH CHECK (is_bypass_rls() OR tenant_id = current_app_tenant());

-- 4. Lançamentos financeiros e conferência de pagamentos do evento
CREATE TABLE IF NOT EXISTS fair_event_financial_entries (
    id UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    event_id UUID NOT NULL REFERENCES fair_events(id) ON DELETE CASCADE,
    entry_type VARCHAR(20) NOT NULL,
    payment_method VARCHAR(32),
    description VARCHAR(255) NOT NULL,
    value NUMERIC(15, 2) NOT NULL DEFAULT 0.00,
    verified_value NUMERIC(15, 2),
    created_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS idx_fair_event_financial_tenant_id ON fair_event_financial_entries(tenant_id);
CREATE INDEX IF NOT EXISTS idx_fair_event_financial_event_id ON fair_event_financial_entries(event_id);

ALTER TABLE fair_event_financial_entries ENABLE ROW LEVEL SECURITY;
ALTER TABLE fair_event_financial_entries FORCE ROW LEVEL SECURITY;

CREATE POLICY fair_event_financial_entries_tenant_isolation_policy ON fair_event_financial_entries
    AS PERMISSIVE FOR ALL
    USING (is_bypass_rls() OR tenant_id = current_app_tenant())
    WITH CHECK (is_bypass_rls() OR tenant_id = current_app_tenant());
