-- Último número usado por loja, tipo (PED, PED-FAT, PED-DOA, ORC) e dia. Antes o número era sorteado e podia repetir.
-- A versão anterior da API continua sorteando 4 dígitos durante a troca; os novos têm 5, então nunca coincidem.
CREATE TABLE order_numbering (
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    prefix VARCHAR(20) NOT NULL,
    day DATE NOT NULL, -- dia no fuso America/Sao_Paulo
    last_number BIGINT NOT NULL,
    PRIMARY KEY (tenant_id, prefix, day)
);

ALTER TABLE order_numbering ENABLE ROW LEVEL SECURITY;
ALTER TABLE order_numbering FORCE ROW LEVEL SECURITY;

CREATE POLICY order_numbering_tenant_isolation_policy ON order_numbering
    AS PERMISSIVE FOR ALL
    USING (is_bypass_rls() OR tenant_id = current_app_tenant())
    WITH CHECK (is_bypass_rls() OR tenant_id = current_app_tenant());
