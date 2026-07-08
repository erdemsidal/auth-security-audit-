package com.authsecurity.audit.security;

import java.time.LocalDateTime;
import java.util.List;
import java.util.stream.Collectors;

import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

import com.authsecurity.audit.user.UserRepository;
import com.authsecurity.audit.user.entity.User;

@Service
public class CustomUserDetailsService implements UserDetailsService {

      
    private final UserRepository userRepository;

    public CustomUserDetailsService(UserRepository userRepository) {
        this.userRepository = userRepository; 
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        User user = userRepository.findByEmail(username).orElseThrow(
            () -> new UsernameNotFoundException("Kullanıcı Bulunamadı" + username));

        List<GrantedAuthority> authorities = user.getRoles().stream().map(
            role -> new SimpleGrantedAuthority("ROLE_" + role.getName())
        ).collect(Collectors.toList());

        // Hesap kilit kontrolü (OWASP A07:2021): lockedUntil gelecekteyse hesap kilitlidir.
        // Bu, JWT ile gelen isteklerde de kilidin uygulanmasını sağlar (savunma derinliği).
        boolean accountLocked = user.getLockedUntil() != null
                && user.getLockedUntil().isAfter(LocalDateTime.now());

        return org.springframework.security.core.userdetails.User.builder()
                .username(user.getEmail())
                .password(user.getPassword())
                .authorities(authorities)
                .disabled(!user.isEnabled())
                .accountLocked(accountLocked)
                .build();
    }

}