# Auth Security API

JWT tabanlı bir kimlik doğrulama servisi — **ve** aynı zamanda kendi kendine
yürütülmüş bir güvenlik denetimi. Bu depo iki şeyi birden gösterir: (1) üretim
kalitesinde çalışan bir authentication API'si, ve (2) o API'nin nasıl
saldırıya uğratılıp nasıl sağlamlaştırıldığının adım adım kaydı.

## Fikir: "çalışıyor" yetmez, "neden güvenli" de bilinmeli

Çoğu portföy projesi çalıştığını gösterir ama güvenli olup olmadığını
sorgulamaz. Bu proje tersini yapar: önce bilerek zafiyetli bir sürüm üretilir
(`vulnerable` branch), gerçek saldırı araçlarıyla (OWASP ZAP, sqlmap, hydra,
hashcat) taranır, bulunan her açık OWASP Top 10 prensiplerine göre kapatılır
(`main` branch) ve tüm süreç burada belgelenir.

Bu yüzden depoda **iki branch** vardır:

- **`vulnerable`** — eğitim amaçlı, bilinçli zafiyetler içerir (zayıf secret,
  ham SQL, şifre loglama). Gerçek kullanım için değildir.
- **`main`** — sağlamlaştırılmış, üretime yakın sürüm. Denetimin "after" hâli.

Bir bulgunun gerçekten kapatıldığının kanıtı, iki branch arasındaki **diff**'tir.

## Nasıl çalışır

Servis klasik bir access + refresh token akışı kurar:

1. **Kayıt** (`POST /api/auth/register`) — şifre BCrypt ile hash'lenip saklanır,
   düz metin asla veritabanına yazılmaz.
2. **Giriş** (`POST /api/auth/login`) — kimlik doğrulanır; kısa ömürlü bir
   **access token** (JWT, ~15 dk) ve uzun ömürlü bir **refresh token** döner.
3. **Yenileme** (`POST /api/auth/refresh`) — refresh token Redis'te tutulur;
   her yenilemede *rotation* yapılır (eski token geçersizleşir, yenisi verilir).
4. **Çıkış** (`POST /api/auth/logout`) — refresh token Redis'ten silinir,
   böylece sunucu tarafında iptal edilebilir.
5. **Korumalı erişim** (`GET /api/users/me`) — geçerli JWT olmadan erişilemez.

| Method | Yol | Açıklama |
|--------|-----|----------|
| `POST` | `/api/auth/register` | Kullanıcı kaydı (BCrypt) |
| `POST` | `/api/auth/login` | Giriş — access + refresh token |
| `POST` | `/api/auth/refresh` | Token yenileme (rotation) |
| `POST` | `/api/auth/logout` | Refresh token'ı sunucudan siler |
| `GET`  | `/api/users/me` | Oturum sahibi bilgisi (JWT korumalı) |

## Teknoloji

- **Spring Boot 3** (Java 21, virtual threads), Spring Security, Spring Data JPA
- **PostgreSQL + Flyway** (şema migration), **Redis** (refresh token deposu)
- **JWT** (jjwt, HS512 — imza anahtarı uzunluğa göre otomatik seçilir)
- **Bucket4j** (rate limiting)
- **Docker / Docker Compose** (lokal Postgres + Redis)
- Denetim araçları: **OWASP ZAP, sqlmap, hydra, jwt_tool, hashcat, curl**

---

## Güvenlik Denetimi

### Before / After — ele alınan zafiyetler

Aşağıdaki altı zafiyet `vulnerable` branch'inde gerçek dünyada sık görülen
hatalar olarak bırakıldı; her biri `main`'de OWASP prensipleriyle kapatıldı.

| # | Zafiyet (`vulnerable`) | OWASP | Onarım (`main`) |
|---|---|---|---|
| 1 | Login ham SQL ile string birleştiriyor | A03 – Injection | Spring Data JPA parametrize sorgu |
| 2 | Rate limiting yok, sınırsız login denemesi | A07 – Auth Failures | Bucket4j IP bazlı 5/dk + 5 hatada hesap kilitleme |
| 3 | JWT secret zayıf/tahmin edilebilir (`secret123…`) | A02 – Cryptographic Failures | 64 byte, env değişkeninden okunan rastgele secret |
| 4 | Refresh token sunucuda iptal edilemiyor | A07 – Auth Failures | Redis'te rotation + revoke; her yenilemede eski token geçersiz |
| 5 | Güvenlik header'ları eksik (CSP, HSTS, X-Frame-Options) | A05 – Misconfiguration | Spring Security header filtresi ile eklendi |
| 6 | Şifreler düz metin loglanıyor | A09 – Logging Failures | Audit log yalnız event tipi tutar, hassas veri yok |

> `main` bazı zafiyetleri (#1, #3, #6) hiç almadı — bunlar yalnızca `vulnerable`
> branch'e enjekte edildi. O yüzden `main` için "before" bir kod değil, kasıtlı
> olarak bozulmuş kardeş branch'tir.

### OWASP ZAP taraması — before / after

Aynı ZAP API (OpenAPI) aktif taraması iki branch'e de çalıştırıldı. Ham
raporlar `docs/zap-reports/` altında (before → `vulnerable`, after → `main`).
En çarpıcı sonuç: `vulnerable`'da otomatik olarak doğrulanan SQL Injection,
`main`'de tamamen kayboldu.

| Bulgu | Before (`vulnerable`) | After (`main`) |
|---|---|---|
| **SQL Injection** [40018] — `/api/auth/login` | ⚠️ Doğrulandı | ✅ Yok (parametrize JPA) |
| **CORP header eksik** [90004] | ⚠️ Var | ✅ Yok (header eklendi) |
| High / Medium risk uyarısı | var | **0 / 0** |
| Server Error (500) | 2× (biri SQLi) | 1× (yalnız `/v3/api-docs/` — springdoc tuhaflığı, güvenlik dışı) |
| 4xx yanıtlar | — | 401 / 429 / 423 = savunma katmanları çalışıyor |

Taramadaki 429/423 gibi 4xx yanıtları bir hata değil; eklenen rate limiting ve
hesap kilitleme katmanlarının **çalıştığının** kanıtıdır.

### Bağımsız penetrasyon testleri (`main`)

Otomatik taramanın ötesinde, `main` branch'i gerçek saldırı araçlarıyla elle
test edildi. Amaç "acaba gerçekten kırılıyor mu?" sorusunu yanıtlamaktı —
hiçbir saldırı sistemi kıramadı.

| Test | Araç | Sonuç |
|------|------|-------|
| SQL Injection | sqlmap (JSON body, tüm parametreler) | ✅ `not injectable` |
| Brute-force / rate limiting | hydra, sqlmap | ✅ Yoğun `429` — limit aktif |
| Otomatik zafiyet taraması | OWASP ZAP (119 kural) | ✅ **FAIL: 0, PASS: 119** |
| JWT — geçersiz/sahte token | curl | ✅ `403` reddedildi |
| JWT — `alg:none` saldırısı | curl (imzasız ROLE_ADMIN token) | ✅ `403` reddedildi |
| JWT secret crack | jwt_tool + hashcat (rockyou + best64, ~1.1 milyar) | ✅ `Exhausted, Recovered: 0` |
| Privilege escalation | register'a `"roles":["ROLE_ADMIN"]` | ✅ Bilinmeyen alan reddedildi |
| Bilgi sızıntısı | Hatalı istek yanıtları | ✅ Stack trace istemciye sızmıyor |

### Denetimde bulunan & düzeltilen config açığı

Testler kodun sağlam olduğunu gösterdi; tek gerçek zayıflık bir **yapılandırma**
meselesiydi.

`application.yml` içindeki `secret: ${JWT_SECRET:<base64-default>}` yapısı,
`JWT_SECRET` ortam değişkeni set edilmezse uygulamayı sessizce bilinen bir zayıf
default'a düşürüyordu (base64 çözümü: `default-dev-secret-do-not-use-in-production-…`).
Bu default herkesçe bilinebilir olduğundan, onu bilen biri geçerli token
üretebilirdi.

**Düzeltme (commit `f1fa639`):**
- `application.yml` → `secret: ${JWT_SECRET}` (fallback kaldırıldı). Artık secret
  yoksa uygulama başlamayı reddeder (`WeakKeyException → APPLICATION FAILED TO
  START`) — sessiz başarısızlık yerine gürültülü başarısızlık.
- Gerçek secret git-ignored `.env` dosyasında tutulur; `openssl rand -base64 64`
  ile üretilir.
- `dev` profili zararsız bir default'la lokal geliştirmeye devam eder; `prod`
  profili secret'ı zorunlu env değişkeninden alır.

> **git geçmişindeki `secret123…` hakkında:** Bu değer yalnızca `vulnerable`
> branch'inde, bilinçli zafiyet #3 olarak bulunur (commit `b15968f`). `main`'e
> hiç girmedi ve hiçbir zaman gerçek bir secret'ı korumadı — bir demonstrasyon
> artefaktıdır, kaza eseri sızıntı değildir.

---

## Yapılandırma

### JWT_SECRET (zorunlu)

`main` branch'inde JWT imza anahtarının **fallback'i yoktur** — production'da
`JWT_SECRET` ortam değişkeni set edilmek zorundadır, yoksa uygulama başlamaz.
Bu bilinçli bir tasarım kararıdır: zayıf bir anahtarla sessizce çalışmaktansa,
hiç çalışmamak daha güvenlidir.

Güçlü bir secret üret (64 byte → HS512):

```bash
openssl rand -base64 64
```

Değeri ortama ver:

```bash
# Doğrudan env değişkeni (prod)
export JWT_SECRET="<üretilen-değer>"

# veya docker-compose için .env dosyası (git-ignored)
echo "JWT_SECRET=<üretilen-değer>" >> .env
```

Başlangıç için `.env.example` şablonunu kopyalayabilirsin:

```bash
cp .env.example .env   # sonra JWT_SECRET'ı doldur
```

### Lokal geliştirme

- Varsayılan profil `dev`'dir; `JWT_SECRET` set edilmezse `application-dev.yml`
  içindeki **bilinçli zayıf** dev default'u kullanılır — lokal geliştirme için
  kolaylık sağlar, üretimde asla kullanılmaz.
- `prod` profili (`SPRING_PROFILES_ACTIVE=prod`) default içermez; secret env'den
  gelmek zorundadır.

## Lokal Çalıştırma

```bash
docker compose up -d          # PostgreSQL + Redis
./mvnw spring-boot:run        # API → localhost:8080 (dev profili)
```

İlk açılışta Flyway migration'ları otomatik uygulanır. `Started
AuthSecurityAuditApplication` satırını görünce servis hazırdır.

## Güvenlik Notu

- Secret'lar **asla** koda veya git'e yazılmaz. `.env` git-ignored'dır ve öyle kalmalı.
- Bir secret bir kez git'e girdiyse "yanmış" sayılır — silmeye çalışmak yerine
  **rotate** edilmelidir (yeni secret'a geçince eski token'lar zaten geçersizleşir).
- Depo public'tir; `vulnerable` branch'indeki zayıf secret'lar bilinçli demo
  içeriğidir, gerçek anahtar değildir.

## Sonraki Adımlar (bu depoya dahil değil)

- AWS'e deploy (EC2/ECS + RDS)
- GitHub Actions ile CI/CD pipeline
