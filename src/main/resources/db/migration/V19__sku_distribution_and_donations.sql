-- Livro para doação e para download gratuito, e as solicitações de doação feitas pelos clientes.
-- Coluna opcional (nula = à venda): a versão anterior da API continua gravando SKUs durante a troca.
ALTER TABLE skus ADD COLUMN IF NOT EXISTS distribution VARCHAR(20);

CREATE TABLE donation_requests (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    -- Filial que envia: é ela que define quem da equipe pode responder
    company_id UUID NOT NULL REFERENCES companies(id) ON DELETE CASCADE,
    customer_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    customer_name VARCHAR(255) NOT NULL,
    customer_email VARCHAR(255) NOT NULL,
    customer_document VARCHAR(14) NOT NULL,
    customer_phone VARCHAR(30),
    sku_id UUID NOT NULL REFERENCES skus(id) ON DELETE CASCADE,
    sku_code VARCHAR(100) NOT NULL,
    product_title VARCHAR(500) NOT NULL,
    quantity INT NOT NULL CHECK (quantity > 0),
    digital BOOLEAN NOT NULL,
    message VARCHAR(1000),
    shipping_carrier VARCHAR(50),
    shipping_service VARCHAR(50),
    -- Frete calculado pelo servidor e mostrado ao cliente no momento do pedido
    shipping_amount NUMERIC(15, 2) NOT NULL DEFAULT 0,
    address_street VARCHAR(255),
    address_number VARCHAR(50),
    address_complement VARCHAR(255),
    address_neighborhood VARCHAR(255),
    address_city VARCHAR(255),
    address_state VARCHAR(2),
    address_zip VARCHAR(8),
    status VARCHAR(20) NOT NULL,
    rejection_reason VARCHAR(500),
    decided_by VARCHAR(255),
    decided_at TIMESTAMPTZ,
    order_id UUID REFERENCES orders(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX idx_donation_requests_tenant_status ON donation_requests (tenant_id, status, created_at DESC);
CREATE INDEX idx_donation_requests_customer ON donation_requests (tenant_id, customer_id);
-- Um pedido por livro de cada vez: clique duplo ou insistência não enche a fila
CREATE UNIQUE INDEX uk_donation_requests_pending ON donation_requests (tenant_id, customer_id, sku_id)
    WHERE status = 'SOLICITADA';

ALTER TABLE donation_requests ENABLE ROW LEVEL SECURITY;
ALTER TABLE donation_requests FORCE ROW LEVEL SECURITY;

CREATE POLICY donation_requests_tenant_isolation_policy ON donation_requests
    AS PERMISSIVE FOR ALL
    USING (is_bypass_rls() OR tenant_id = current_app_tenant())
    WITH CHECK (is_bypass_rls() OR tenant_id = current_app_tenant());
