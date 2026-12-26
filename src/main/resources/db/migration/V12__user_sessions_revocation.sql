-- Encerramento imediato de sessões (ver UserSessionStore).
-- session_version: gravada em cada token; aumentar o valor derruba todas as sessões do usuário
-- (bloqueio e troca de senha). Tokens emitidos antes desta versão não têm o campo e valem como 0.
ALTER TABLE users ADD COLUMN IF NOT EXISTS session_version INTEGER NOT NULL DEFAULT 0;

-- Sessões encerradas uma a uma (botão "Sair"). A linha só é necessária até o refresh token vencer.
CREATE TABLE IF NOT EXISTS revoked_sessions (
    session_id UUID PRIMARY KEY,
    user_id UUID NOT NULL REFERENCES users(id) ON DELETE CASCADE,
    tenant_id UUID NOT NULL REFERENCES tenants(id) ON DELETE CASCADE,
    expires_at TIMESTAMPTZ NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_revoked_sessions_expires_at ON revoked_sessions (expires_at);

ALTER TABLE revoked_sessions ENABLE ROW LEVEL SECURITY;
ALTER TABLE revoked_sessions FORCE ROW LEVEL SECURITY;

CREATE POLICY revoked_sessions_tenant_isolation_policy ON revoked_sessions
    AS PERMISSIVE
    FOR ALL
    USING (is_bypass_rls() OR tenant_id = current_app_tenant())
    WITH CHECK (is_bypass_rls() OR tenant_id = current_app_tenant());
