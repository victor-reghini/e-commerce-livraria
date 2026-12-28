-- Tipo do pedido e aprovação do orçamento pelo comprador. Colunas opcionais: a versão anterior da API continua
-- funcionando durante a troca, e pedido sem tipo é classificado pela forma de pagamento (ver Order.getOrderType).
ALTER TABLE orders ADD COLUMN IF NOT EXISTS order_type VARCHAR(20);

ALTER TABLE corporate_budgets
    ADD COLUMN IF NOT EXISTS sale_type VARCHAR(20) NOT NULL DEFAULT 'VENDA_A_PRAZO',
    -- SHA-256 do token do link enviado ao comprador; o token em si não é guardado
    ADD COLUMN IF NOT EXISTS approval_token_hash VARCHAR(64),
    ADD COLUMN IF NOT EXISTS approval_token_expires_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS buyer_decision_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS buyer_decision_name VARCHAR(255);

CREATE UNIQUE INDEX IF NOT EXISTS uk_budgets_approval_token ON corporate_budgets (approval_token_hash);
