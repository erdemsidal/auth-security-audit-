package com.authsecurity.audit.auth;

import com.authsecurity.audit.auth.dto.AuthResponse;
import com.authsecurity.audit.auth.dto.LoginRequest;
import com.authsecurity.audit.auth.dto.RegisterRequest;
import com.authsecurity.audit.auth.dto.TokenRefreshResponse;
import com.authsecurity.audit.common.exception.ConflictException;
import com.authsecurity.audit.common.exception.ResourceNotFoundException;
import com.authsecurity.audit.security.CustomUserDetailsService;
import com.authsecurity.audit.security.JwtTokenProvider;
import com.authsecurity.audit.security.RefreshTokenService;
import com.authsecurity.audit.user.RoleRepository;
import com.authsecurity.audit.user.UserRepository;
import com.authsecurity.audit.user.dto.UserResponse;
import com.authsecurity.audit.user.entity.Role;
import com.authsecurity.audit.user.entity.User;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.BadCredentialsException;
import org.springframework.security.authentication.LockedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Set;

@Slf4j // Lombok: otomatik olarak private static final Logger log = ... üretir
@Service
public class AuthService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtTokenProvider jwtTokenProvider;
    private final RefreshTokenService refreshTokenService;
    private final AuthenticationManager authenticationManager;
    private final CustomUserDetailsService customUserDetailsService;

    // Hesap kilitleme parametreleri (OWASP A07:2021)
    private static final int MAX_FAILED_ATTEMPTS = 5;
    private static final long LOCK_DURATION_MINUTES = 15;

    // Constructor injection: tüm bağımlılıklar Spring tarafından otomatik enjekte edilir
    public AuthService(UserRepository userRepository,
                       RoleRepository roleRepository,
                       PasswordEncoder passwordEncoder,
                       JwtTokenProvider jwtTokenProvider,
                       RefreshTokenService refreshTokenService,
                       AuthenticationManager authenticationManager,
                       CustomUserDetailsService customUserDetailsService) {
        this.userRepository = userRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtTokenProvider = jwtTokenProvider;
        this.refreshTokenService = refreshTokenService;
        this.authenticationManager = authenticationManager;
        this.customUserDetailsService = customUserDetailsService;
    }

    /**
     * Yeni kullanıcı kaydı oluşturur.
     * Token üretmez — kullanıcı kayıt olduktan sonra ayrıca login yapmalıdır.
     */
    @Transactional
    public UserResponse register(RegisterRequest request) {
        // Email daha önce kayıtlı mı kontrol et; varsa ConflictException fırlat (409)
        if (userRepository.existsByEmail(request.email())) {
            log.warn("Kayıt başarısız — email zaten mevcut: {}", request.email());
            throw new ConflictException("Bu email adresi zaten kayıtlı: " + request.email());
        }

        // Varsayılan ROLE_USER rolünü veritabanından bul
        Role userRole = roleRepository.findByName(Role.ROLE_USER)
                .orElseThrow(() -> new ResourceNotFoundException("Varsayılan rol bulunamadı: " + Role.ROLE_USER));

        // Yeni kullanıcı entity'sini oluştur; şifreyi BCrypt ile hashle
        User user = User.builder()
                .firstName(request.firstName())
                .lastName(request.lastName())
                .email(request.email())
                .password(passwordEncoder.encode(request.password())) // Ham şifre asla DB'ye yazılmaz
                .enabled(true)
                .roles(Set.of(userRole)) // Varsayılan olarak ROLE_USER atanır
                .build();

        // Kullanıcıyı veritabanına kaydet
        User savedUser = userRepository.save(user);

        log.info("Yeni kullanıcı kaydedildi — id: {}, email: {}", savedUser.getId(), savedUser.getEmail());

        // Entity → DTO dönüşümü; entity asla doğrudan client'a expose edilmez
        return UserResponse.fromEntity(savedUser);
    }

    /**
     * Kullanıcı girişi yapar, access token ve refresh token üretir.
     */
    public AuthResponse login(LoginRequest request) {
        // Kullanıcıyı önceden çek: kilit kontrolü ve başarısız deneme sayacı için gerekli.
        // Kullanıcı yoksa null; bu durumda enumeration'ı önlemek için aynı hatalı-kimlik akışı çalışır.
        User user = userRepository.findByEmail(request.email()).orElse(null);

        // Hesap kilitliyse girişi hemen reddet (şifre doğru olsa bile)
        if (user != null && isAccountLocked(user)) {
            log.warn("Giriş reddedildi — hesap kilitli: {}", request.email());
            throw new LockedException(
                    "Hesabınız çok fazla başarısız deneme nedeniyle geçici olarak kilitlendi. "
                    + "Lütfen " + LOCK_DURATION_MINUTES + " dakika sonra tekrar deneyin.");
        }

        try {
            // AuthenticationManager ile email + şifre doğrulaması yap
            Authentication authentication = authenticationManager.authenticate(
                    new UsernamePasswordAuthenticationToken(request.email(), request.password())
            );

            // Başarılı giriş: varsa başarısız deneme sayacını sıfırla
            if (user != null && user.getFailedAttempts() > 0) {
                user.setFailedAttempts(0);
                user.setLockedUntil(null);
                userRepository.save(user);
            }

            // Doğrulanmış kullanıcının detaylarını al ve JWT access token üret (kısa ömürlü — 15 dk)
            UserDetails userDetails = (UserDetails) authentication.getPrincipal();
            String accessToken = jwtTokenProvider.generateToken(userDetails);

            // response için kullanıcı bilgisi lazım (yukarıda çekildi; garanti için tekrar doğrula)
            User loggedInUser = (user != null) ? user : userRepository.findByEmail(request.email())
                    .orElseThrow(() -> new ResourceNotFoundException("Kullanıcı bulunamadı: " + request.email()));

            // Redis'te refresh token oluştur (uzun ömürlü — 7 gün, UUID tabanlı)
            String refreshToken = refreshTokenService.createRefreshToken(loggedInUser.getId());

            log.info("Kullanıcı giriş yaptı — email: {}", request.email());

            return new AuthResponse(accessToken, refreshToken, UserResponse.fromEntity(loggedInUser));

        } catch (BadCredentialsException ex) {
            // Başarısız giriş: sayacı artır, eşik aşılırsa hesabı kilitle; sonra hatayı ilet (401)
            if (user != null) {
                registerFailedAttempt(user);
            }
            throw ex;
        }
    }

    /**
     * Hesabın şu an kilitli olup olmadığını kontrol eder.
     * Kilit süresi geçmişse sayaçları temizler ve false döner.
     */
    private boolean isAccountLocked(User user) {
        LocalDateTime lockedUntil = user.getLockedUntil();
        if (lockedUntil == null) {
            return false;
        }
        if (lockedUntil.isAfter(LocalDateTime.now())) {
            return true; // henüz kilitli
        }
        // Kilit süresi dolmuş: sayaçları sıfırla
        user.setLockedUntil(null);
        user.setFailedAttempts(0);
        userRepository.save(user);
        return false;
    }

    /**
     * Başarısız giriş sayacını artırır; eşiğe ulaşılınca hesabı belirli süre kilitler.
     */
    private void registerFailedAttempt(User user) {
        int attempts = user.getFailedAttempts() + 1;
        user.setFailedAttempts(attempts);
        if (attempts >= MAX_FAILED_ATTEMPTS) {
            user.setLockedUntil(LocalDateTime.now().plusMinutes(LOCK_DURATION_MINUTES));
            log.warn("Hesap kilitlendi — email: {}, süre: {} dakika", user.getEmail(), LOCK_DURATION_MINUTES);
        }
        userRepository.save(user);
    }

    /**
     * Kullanıcı çıkışı — refresh token'ı Redis'ten siler.
     * Access token client tarafında silinir (stateless yapıda server-side invalidation yok).
     */
    public void logout(String refreshToken) {
        // Refresh token'ı Redis'ten sil; artık bu token ile yeni access token alınamaz
        refreshTokenService.deleteRefreshToken(refreshToken);

        log.info("Kullanıcı çıkış yaptı — refresh token silindi");
    }

    /**
     * Refresh token ile yeni access token ve yeni refresh token üretir (token rotation).
     * Eski refresh token geçersiz hale gelir — çalınmış token tekrar kullanılamaz.
     */
    public TokenRefreshResponse refreshAccessToken(String refreshToken) {
        // Tek çağrıda: eski token doğrulanır → silinir → yeni token üretilir → userId + newToken döner
        // Geçersiz token ise TokenRefreshException fırlatılır (403)
        RefreshTokenService.RotationResult result = refreshTokenService.rotateRefreshToken(refreshToken);

        // userId ile kullanıcıyı bul — yeni access token üretmek için email gerekli
        User user = userRepository.findById(result.userId())
                .orElseThrow(() -> new ResourceNotFoundException("Kullanıcı bulunamadı — id: " + result.userId()));

        // CustomUserDetailsService üzerinden UserDetails al — DRY: UserDetails üretim mantığı tek yerde
        UserDetails userDetails = customUserDetailsService.loadUserByUsername(user.getEmail());

        String newAccessToken = jwtTokenProvider.generateToken(userDetails);

        log.info("Token yenilendi — userId: {}", result.userId());

        // Yeni access token ve yeni refresh token'ı döndür
        return new TokenRefreshResponse(newAccessToken, result.newToken());
    }
}
