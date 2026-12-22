-- Contas temporárias (ex.: administrador inicial de configuração): data a partir da qual a conta deixa de
-- poder autenticar e passa a ser removida automaticamente pela rotina diária (ver
-- TemporaryUserExpirationService). NULL = conta permanente (padrão para todos os usuários).
ALTER TABLE users ADD COLUMN IF NOT EXISTS expires_at TIMESTAMPTZ;
CREATE INDEX IF NOT EXISTS idx_users_expires_at ON users (expires_at) WHERE expires_at IS NOT NULL;
