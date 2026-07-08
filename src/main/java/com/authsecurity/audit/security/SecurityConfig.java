package com.authsecurity.audit.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.config.annotation.authentication.configuration.AuthenticationConfiguration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;

@Configuration // Bu sınıfın bir Spring konfigürasyon sınıfı olduğunu belirtir
@EnableWebSecurity // Spring Security'yi aktif eder ve özelleştirme yapılmasına izin verir
public class SecurityConfig {

    // JWT doğrulama filtremizi enjekte ediyoruz
    private final JwtAuthenticationFilter jwtAuthenticationFilter;

    // Rate limiting filtresi (brute-force koruması)
    private final RateLimitFilter rateLimitFilter;

    public SecurityConfig(JwtAuthenticationFilter jwtAuthenticationFilter, RateLimitFilter rateLimitFilter) {
        this.jwtAuthenticationFilter = jwtAuthenticationFilter;
        this.rateLimitFilter = rateLimitFilter;
    }

    @Bean // SecurityFilterChain bean'i: Tüm HTTP güvenlik kurallarını burada tanımlıyoruz
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        http
                // CSRF korumasını devre dışı bırakıyoruz çünkü JWT tabanlı stateless bir yapı kullanıyoruz;
                // tarayıcı cookie'leri ile çalışmadığımız için CSRF saldırısı riski yoktur
                .csrf(csrf -> csrf.disable())

                // Oturum yönetimini STATELESS yapıyoruz; sunucu tarafında hiçbir session tutulmaz,
                // her istek kendi JWT token'ı ile kimliğini kanıtlamak zorundadır
                .sessionManagement(session -> session
                        .sessionCreationPolicy(SessionCreationPolicy.STATELESS)
                )

                // Güvenlik HTTP header'ları (OWASP A05:2021 – Security Misconfiguration).
                // Bu header'lar tarayıcıya ekstra güvenlik talimatları verir; eksiklikleri ZAP "after" taramasında kapanır.
                .headers(headers -> headers
                        // Clickjacking koruması: sayfa hiçbir <iframe> içinde açılamaz (X-Frame-Options: DENY)
                        .frameOptions(frame -> frame.deny())
                        // Content-Security-Policy: kaynaklar yalnızca kendi origin'den yüklenebilir;
                        // sayfa başka sitelerin iframe'ine gömülemez, eklenti/obje yüklenemez
                        .contentSecurityPolicy(csp -> csp
                                .policyDirectives("default-src 'self'; frame-ancestors 'none'; object-src 'none'"))
                        // HSTS: tarayıcıya "bu siteye 1 yıl boyunca yalnızca HTTPS ile bağlan" der
                        .httpStrictTransportSecurity(hsts -> hsts
                                .includeSubDomains(true)
                                .maxAgeInSeconds(31536000))
                        // Referrer-Policy: dış sitelere URL/referrer bilgisi sızdırılmaz
                        .referrerPolicy(rp -> rp
                                .policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        // Cross-Origin-Resource-Policy: kaynaklarımız başka origin'lerce çekilemez (ZAP alert 90004)
                        .addHeaderWriter(new StaticHeadersWriter("Cross-Origin-Resource-Policy", "same-origin"))
                )

                // Endpoint bazlı yetkilendirme kurallarını tanımlıyoruz
                .authorizeHttpRequests(auth -> auth
                        // Kimlik doğrulama endpoint'leri herkese açık olmalı (login, register, token yenileme)
                        .requestMatchers(
                                "/api/auth/login",
                                "/api/auth/register",
                                "/api/auth/refresh"
                        ).permitAll()

                        // Uygulama sağlık kontrolü endpoint'i; load balancer ve monitoring araçları için açık
                        .requestMatchers("/actuator/health").permitAll()

                        // Swagger/OpenAPI dökümantasyon endpoint'leri; geliştirme ortamında API'yi test etmek için açık
                        .requestMatchers(
                                "/swagger-ui/**",
                                "/v3/api-docs/**"
                        ).permitAll()

                        // Yukarıda belirtilmeyen tüm endpoint'ler kimlik doğrulaması gerektirir
                        .anyRequest().authenticated()
                )

                // JWT filtremizi Spring'in varsayılan UsernamePasswordAuthenticationFilter'ından ÖNCE ekliyoruz;
                // böylece her istek önce JWT kontrolünden geçer, geçerliyse SecurityContext'e kullanıcı bilgisi yazılır
                .addFilterBefore(jwtAuthenticationFilter, UsernamePasswordAuthenticationFilter.class)

                // Rate limit filtresini JWT filtresinden de ÖNCE ekliyoruz; brute-force denemeleri
                // kimlik doğrulama mantığına ulaşmadan 429 ile geri çevrilir
                .addFilterBefore(rateLimitFilter, JwtAuthenticationFilter.class);

        return http.build(); // Yapılandırılmış SecurityFilterChain nesnesini oluştur ve döndür
    }

    @Bean // Şifreleri hashlemek ve doğrulamak için BCrypt algoritmasını kullanıyoruz;
          // BCrypt her hash'te rastgele salt üretir, bu yüzden aynı şifre bile farklı hash'ler verir
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean // AuthenticationManager bean'i; login işleminde kullanıcı adı ve şifreyi doğrulamak için gereklidir.
          // Spring Security'nin AuthenticationConfiguration üzerinden otomatik olarak sağlanır
    public AuthenticationManager authenticationManager(AuthenticationConfiguration authenticationConfiguration) throws Exception {
        return authenticationConfiguration.getAuthenticationManager();
    }
}
