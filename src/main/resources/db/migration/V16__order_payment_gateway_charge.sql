-- Cobrança do Pagar.me (ch_...): é por ela que se cancela ou estorna. O pedido do Pagar.me (or_...) continua em
-- gateway_transaction_id. Nula nos pagamentos simulados e nos anteriores a esta versão.
ALTER TABLE order_payments ADD COLUMN IF NOT EXISTS gateway_charge_id VARCHAR(100);

-- Pagamentos em que o Pagar.me não respondeu a tempo (ver PaymentReconciliationJob). Costuma ter zero linhas.
CREATE INDEX IF NOT EXISTS idx_order_payments_unconfirmed ON order_payments (tenant_id, created_at)
    WHERE gateway_transaction_id IS NULL AND status = 'PENDENTE';
