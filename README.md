# Auth Security API

JWT tabanlı bir kimlik doğrulama servisi — **ve** kendi kendine yapılmış bir güvenlik denetimi.
Amaç sadece çalışan bir auth API kurmak değil, onu bilerek zafiyetli bırakıp
OWASP ZAP ile taramak, bulunan açıkları OWASP Top 10 prensipleriyle kapatmak
ve tüm süreci burada belgelemek.

## Neden bu proje

Çoğu portföy projesi "çalışıyor" der. Bu proje "çalışıyor **ve** neden güvenli
olduğunu biliyorum" diyor — junior seviyede nadir görülen bir fark.

## 10 Günlük Plan

- [x] **Gün 1-3 — Kurulum:** JWT + refresh token akışı, BCrypt şifreleme,
      PostgreSQL, Docker Compose ile lokal geliştirme ortamı
- [x] **Gün 4-5 — Bilinçli zafiyetler:** `vulnerable` branch'inde gerçek
      dünyada sık görülen hatalar bırakıldı (aşağıdaki tablo)
- [x] **Gün 6-7 — Saldırı:** OWASP ZAP ile `vulnerable` branch'e tarama;
      SQL Injection doğrulandı (`docs/zap-reports/`)
- [x] **Gün 8-9 — Onarım:** `main` branch'inde her açık OWASP Top 10
      prensiplerine göre kapatıldı, canlı doğrulandı
- [x] **Gün 10 — Belgeleme:** Before/After tablosu + ZAP karşılaştırması
      aşağıda

## Before / After Güvenlik Denetimi

| # | Zafiyet (vulnerable branch) | OWASP kategorisi | Nasıl kapatıldı (main branch) |
|---|---|---|---|
| 1 | Login endpoint'i ham SQL ile çalışıyor, parametre birleştirme kullanıyor | A03:2021 – Injection | Spring Data JPA + parametrized query'ye geçildi |
| 2 | Rate limiting yok, sınırsız login denemesi | A07:2021 – Identification & Auth Failures | Bucket4j ile IP bazlı rate limiting + 5 başarısız denemeden sonra hesap kilitleme |
| 3 | JWT secret kısa/tahmin edilebilir (`"secret123"`) | A02:2021 – Cryptographic Failures | 32+ karakter, ortam değişkeninden okunan random secret |
| 4 | Refresh token'lar sadece client'ta, sunucu tarafında iptal edilemiyor | A07:2021 – Identification & Auth Failures | Refresh token'lar hashlenip DB'de saklanıyor, revoke edilebiliyor |
| 5 | Güvenlik header'ları eksik (CSP, HSTS, X-Frame-Options yok) | A05:2021 – Security Misconfiguration | Spring Security header filtresi ile eklendi |
| 6 | Şifreler düz metin loglanıyor | A09:2021 – Security Logging Failures | Audit log yalnızca event tipi + IP kaydediyor, hassas veri yok |

## OWASP ZAP Before / After Sonuçları

Aynı OWASP ZAP API (OpenAPI) aktif taraması iki branch'e de çalıştırıldı.
Raporlar `docs/zap-reports/` altında (before → `vulnerable` branch, after → `main`).

| Bulgu | Before (`vulnerable`) | After (`main`) |
|---|---|---|
| **SQL Injection** [40018] — `/api/auth/login` | ⚠️ Doğrulandı | ✅ Yok (parametrize JPA) |
| **Cross-Origin-Resource-Policy header eksik** [90004] | ⚠️ Var | ✅ Yok (header eklendi) |
| High / Medium risk uyarısı | var | **0 / 0** |
| Server Error (500) | 2× (biri SQLi) | 1× (yalnızca `/v3/api-docs/` — springdoc tuhaflığı, güvenlik dışı) |
| 4xx yanıtlar | — | 401 / 429 / 423 = savunma katmanları çalışıyor |

**Doğrulama (main, canlı):** güvenlik header'ları yanıtta mevcut; login'e 6. istekte
`429 Too Many Requests`; 5 başarısız denemeden sonra hesap `423 Locked` (doğru şifreyle bile).

> Not: `main` bazı zafiyetleri (#1 SQLi, #3 zayıf secret, #6 şifre loglama) hiç almadı —
> bunlar yalnızca `vulnerable` branch'e enjekte edildi. `main`'in "after" hâli bu üçü için
> baştan güvenlidir; kanıt iki branch arasındaki diff'tir.

## Teknoloji

- Spring Boot 3.3, Spring Security, Spring Data JPA
- PostgreSQL, Docker / Docker Compose
- JWT (jjwt), Bucket4j (rate limiting)
- OWASP ZAP (güvenlik taraması, ayrı bir araç olarak kullanılacak)

## Lokal Çalıştırma

```bash
docker compose up -d          # PostgreSQL'i başlat
./mvnw spring-boot:run        # API'yi başlat (localhost:8080)
```

## Sonraki Adımlar (bu depoya dahil değil)

- AWS'e deploy (EC2/ECS + RDS), GitHub Actions ile CI/CD
- OWASP ZAP raporlarının `/docs` altına eklenmesi
