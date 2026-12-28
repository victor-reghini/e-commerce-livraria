-- Avisos de NF-e a publicar no RabbitMQ (ver NfeOutboxRelay). A linha nasce na mesma transação que confirma o
-- pagamento do pedido: com o RabbitMQ fora do ar o aviso espera aqui, em vez de se perder.
CREATE TABLE IF NOT EXISTS nfe_outbox (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    -- Sem chave estrangeira: o JPA pode gravar o pedido depois desta linha, na mesma transação.
    order_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    attempts INTEGER NOT NULL DEFAULT 0,
    next_attempt_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ,
    last_error VARCHAR(500)
);
CREATE INDEX IF NOT EXISTS idx_nfe_outbox_pending ON nfe_outbox (next_attempt_at) WHERE published_at IS NULL;
CREATE INDEX IF NOT EXISTS idx_nfe_outbox_published_at ON nfe_outbox (published_at) WHERE published_at IS NOT NULL;

ALTER TABLE nfe_outbox ENABLE ROW LEVEL SECURITY;
ALTER TABLE nfe_outbox FORCE ROW LEVEL SECURITY;

CREATE POLICY nfe_outbox_tenant_isolation_policy ON nfe_outbox
    AS PERMISSIVE
    FOR ALL
    USING (is_bypass_rls() OR tenant_id = current_app_tenant())
    WITH CHECK (is_bypass_rls() OR tenant_id = current_app_tenant());
