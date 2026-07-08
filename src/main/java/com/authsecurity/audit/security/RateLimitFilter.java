package com.authsecurity.audit.security;

import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.Refill;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rate limiting filtresi (OWASP A07:2021 – Identification and Authentication Failures).
 *
 * Bucket4j "token bucket" algoritması ile IP başına kimlik doğrulama isteklerini sınırlar.
 * Amaç: brute-force / credential-stuffing saldırılarını yavaşlatmak.
 *
 * Kural: her IP için dakikada en fazla {@link #CAPACITY} istek. Aşılırsa HTTP 429 döner.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {

    // IP başına ayrı bir kova (bucket) tutulur; thread-safe map
    private final Map<String, Bucket> buckets = new ConcurrentHashMap<>();

    // Dakikada izin verilen maksimum istek sayısı
    private static final int CAPACITY = 5;

    /**
     * Her IP için yeni bir token bucket üretir: kapasite kadar jeton, dakikada tamamen dolar.
     */
    private Bucket newBucket() {
        Bandwidth limit = Bandwidth.classic(CAPACITY, Refill.greedy(CAPACITY, Duration.ofMinutes(1)));
        return Bucket.builder().addLimit(limit).build();
    }

    /**
     * Filtre yalnızca kimlik doğrulama uçlarına (POST /api/auth/login ve /register) uygulanır;
     * diğer tüm istekler sınırlamadan geçer.
     */
    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getServletPath();
        boolean isAuthPost = "POST".equalsIgnoreCase(request.getMethod())
                && ("/api/auth/login".equals(path) || "/api/auth/register".equals(path));
        return !isAuthPost;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request,
                                    HttpServletResponse response,
                                    FilterChain filterChain) throws ServletException, IOException {
        String clientIp = resolveClientIp(request);
        Bucket bucket = buckets.computeIfAbsent(clientIp, key -> newBucket());

        if (bucket.tryConsume(1)) {
            // Jeton mevcut: isteğe izin ver
            filterChain.doFilter(request, response);
        } else {
            // Jeton bitti: 429 Too Many Requests döndür ve zinciri durdur
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_JSON_VALUE);
            response.setCharacterEncoding("UTF-8");
            response.getWriter().write(
                    "{\"status\":429,\"error\":\"Too Many Requests\","
                    + "\"message\":\"Cok fazla deneme yaptiniz. Lutfen bir dakika sonra tekrar deneyin.\"}");
        }
    }

    /**
     * İstemci IP'sini çözer. Proxy/load balancer arkasında X-Forwarded-For header'ı öncelikli kullanılır.
     */
    private String resolveClientIp(HttpServletRequest request) {
        String forwarded = request.getHeader("X-Forwarded-For");
        if (StringUtils.hasText(forwarded)) {
            return forwarded.split(",")[0].trim();
        }
        return request.getRemoteAddr();
    }
}
