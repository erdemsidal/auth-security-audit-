-- ═══════════════════════════════════════════════════════
-- V4: Hesap kilitleme kolonları (OWASP A07:2021)
-- Ardışık başarısız girişleri sayar ve eşik aşılınca hesabı geçici kilitler.
-- ═══════════════════════════════════════════════════════

ALTER TABLE users
    ADD COLUMN failed_attempts INT       NOT NULL DEFAULT 0,
    ADD COLUMN locked_until    TIMESTAMP NULL;
