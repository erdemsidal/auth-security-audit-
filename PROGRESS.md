# Auth Security Audit — Yol Haritası & Durum

Bu dosya projenin mevcut durumunu ve README'deki 10 günlük plana göre **ne tamam, ne eksik** olduğunu sıra sıra gösterir.
Kutucuk işaretli (`[x]`) maddeler kod tabanında **doğrulanmış** olarak mevcuttur.

> Son güncelleme: kod incelemesi + yeniden markalama sonrası (`com.authsecurity.audit`).

---

## Genel Durum Özeti

| Alan | Durum |
|------|-------|
| Temel auth altyapısı (JWT, refresh, BCrypt) | ✅ Tamam |
| Yeniden markalama (boilerplate → auth-security-audit) | ✅ Tamam |
| Docker Compose (Postgres + Redis) | ✅ Çalışıyor |
| Güvenlik denetimi çekirdeği (rate limit, lockout, header, audit) | ❌ Eksik |
| `vulnerable` branch | ❌ Yok |
| OWASP ZAP taraması + raporlar | ❌ Yok |

---

## Faz 0 — Kurulum & Altyapı  (README: Gün 1-3)

- [x] JWT access token üretimi — `security/JwtTokenProvider.java`
- [x] Refresh token akışı + rotation — `security/RefreshTokenService.java` (Redis, opaque UUID)
- [x] BCrypt şifreleme — `security/SecurityConfig.java` (`BCryptPasswordEncoder`)
- [x] PostgreSQL + JPA + Flyway migration'ları — `resources/db/migration/V1..V2`
- [x] Docker Compose (Postgres + Redis) — `docker-compose.yml` (container: `authsecurity-postgres`, `authsecurity-redis`)
- [x] Login / Register / Logout / Refresh endpoint'leri — `auth/AuthController.java`
- [x] Global exception handling — `common/exception/GlobalExceptionHandler.java`
- [x] Swagger / OpenAPI — `config/OpenApiConfig.java`
- [x] Yeniden markalama tamamlandı (paket `com.authsecurity.audit`)
- [x] **Derleme doğrulaması** — `.\mvnw.cmd clean compile` → BUILD SUCCESS (33 dosya derlendi)
- [ ] **README tutarsızlıklarını gider** — Spring Boot sürümü (3.4.5), teknoloji listesine Redis/Flyway/Sentry ekle

---

## Faz 1 — Bilinçli Zafiyetler / `vulnerable` branch  (README: Gün 4-5)

- [ ] `main`'den `vulnerable` branch oluştur
- [ ] **#1 SQL Injection** — `UserRepository`'ye ham SQL string-concat sorgu ekle, `AuthService.login` kullansın
- [ ] **#2 Rate limit yok** — mevcut durum zaten "before" (dokunma)
- [ ] **#3 Zayıf JWT secret** — `application.yml`'de secret'ı `"secret123"` gibi kısa yap
- [ ] **#4 Server-side revoke yok** — refresh token'ı server tarafında iptal edilemez bırak
- [ ] **#5 Güvenlik header yok** — mevcut durum zaten "before"
- [ ] **#6 Şifre loglama** — `AuthService.login`'e ham şifre loglayan satır ekle
- [ ] Branch'i lokal ayağa kaldırıp ZAP taramasına hazırla (deploy etme)

---

## Faz 2 — Saldırı / OWASP ZAP  (README: Gün 6-7)

- [ ] `docs/zap-reports/` klasörünü oluştur
- [ ] `vulnerable` branch'e OWASP ZAP baseline/full scan çalıştır
- [ ] HTML + PNG raporlarını `docs/zap-reports/` altına kaydet
- [ ] Bulguları README tablosundaki OWASP kategorileriyle eşleştir

---

## Faz 3 — Onarım / `main` branch  (README: Gün 8-9)

- [x] **#1 Injection onarımı** — `main` zaten güvenli: `AuthenticationManager` + parametrize JPA `findByEmail`
- [x] **#2 Rate limiting (Bucket4j)**
  - [x] `pom.xml` → `com.bucket4j:bucket4j-core` bağımlılığı
  - [x] `security/RateLimitFilter.java` (IP bazlı, 5 istek/dk, 429)
  - [x] `SecurityConfig` filtre zincirine ekle (JWT filtresinden önce)
- [x] **#2b Hesap kilitleme (5 başarısız deneme / 15 dk)**
  - [x] `user/entity/User.java` → `failedAttempts`, `lockedUntil` alanları
  - [x] `resources/db/migration/V4__add_account_lock_columns.sql` (V3 refresh_tokens tarafından alınmıştı)
  - [x] `AuthService.login` sayac + kilit mantığı, `CustomUserDetailsService` kilit kontrolü, `GlobalExceptionHandler` 423
- [x] **#3 Güçlü JWT secret** — `main` zaten env tabanlı `${JWT_SECRET:...}` + güçlü varsayılan
- [x] **#4 Refresh token revoke** — KARAR: Seçenek A (Redis + rotation + `deleteRefreshToken` zaten mevcut)
- [x] **#5 Güvenlik header'ları** — `SecurityConfig` → CSP, HSTS, X-Frame-Options, Referrer-Policy, CORP
- [x] **#6 Güvenli audit log** — `main`'de şifre loglama yok (opsiyonel: ayrı `SecurityEventLogger` ileride)

---

## Faz 4 — Test & Belgeleme  (README: Gün 10)

- [x] **After ZAP taraması** — `main`'e OWASP ZAP API active scan; High/Medium **0**, SQLi & CORP uyarısı kayboldu (`docs/zap-reports/zap-report-after.*`)
- [x] **Canlı doğrulama** — header'lar mevcut, login 6. istekte `429`, 5 başarısız → `423 Locked`
- [x] README "Before/After" tablosunu gerçek ZAP bulgularıyla doldur
- [x] README 10 günlük plan kutucuklarını işaretle
- [ ] (opsiyonel) Rate limit / kilitleme / rotation / header birim testleri — `src/test/java`
- [ ] (opsiyonel) ZAP HTML rapor ekran görüntülerini README'ye linkle

---

## Bekleyen Kararlar

- [ ] **Refresh token depolama:** Redis + rotation (mevcut) mi, DB'ye taşınıp hash'lenip revoke edilebilir mi? (README satır 33 ikincisini ima ediyor)
