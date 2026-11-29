-- =========================================================================================
-- Migración V8: Soporte de segundo factor TOTP (Google Authenticator RFC 6238) en usuarios_login
-- =========================================================================================

ALTER TABLE usuarios_login
    ADD COLUMN IF NOT EXISTS totp_secret           TEXT,
    ADD COLUMN IF NOT EXISTS totp_pending_secret   TEXT,
    ADD COLUMN IF NOT EXISTS totp_habilitado       BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN IF NOT EXISTS totp_fecha_activacion TIMESTAMP;
