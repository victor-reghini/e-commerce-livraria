-- Venda a prazo: filial e endereço de entrega do orçamento, envio do espelho e liberação excepcional da trava de
-- inadimplência. Só colunas novas e opcionais: a versão anterior da API continua funcionando durante a troca.
ALTER TABLE corporate_budgets
    ADD COLUMN IF NOT EXISTS company_id UUID REFERENCES companies(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS shipping_address_street VARCHAR(255),
    ADD COLUMN IF NOT EXISTS shipping_address_number VARCHAR(50),
    ADD COLUMN IF NOT EXISTS shipping_address_complement VARCHAR(255),
    ADD COLUMN IF NOT EXISTS shipping_address_neighborhood VARCHAR(100),
    ADD COLUMN IF NOT EXISTS shipping_address_city VARCHAR(100),
    ADD COLUMN IF NOT EXISTS shipping_address_state VARCHAR(2),
    ADD COLUMN IF NOT EXISTS shipping_address_zip_code VARCHAR(20),
    ADD COLUMN IF NOT EXISTS mirror_sent_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS lock_released_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS lock_released_by UUID REFERENCES users(id) ON DELETE SET NULL,
    ADD COLUMN IF NOT EXISTS lock_release_reason TEXT;
