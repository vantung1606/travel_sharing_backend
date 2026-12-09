package com.wayfare.security;

import com.wayfare.entity.User;
import com.wayfare.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.authentication.WebAuthenticationDetailsSource;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;

@Component
@RequiredArgsConstructor
@Slf4j
public class JwtAuthenticationFilter extends OncePerRequestFilter {

    private final JwtTokenProvider tokenProvider;
    private final ObjectProvider<com.wayfare.modules.admin.service.PermissionService> permissionServiceProvider;
    private final UserRepository userRepository;
    private final TokenRevocationService tokenRevocationService;

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        try {
            String jwt = getJwtFromRequest(request);

            if (StringUtils.hasText(jwt) && tokenProvider.validateToken(jwt) && !tokenRevocationService.isRevoked(jwt)) {
                String email = tokenProvider.getEmailFromToken(jwt);
                User user = userRepository.findByEmail(email).orElse(null);
                if (user != null && isActive(user) && !issuedBeforeInvalidation(jwt, user)) {
                    List<SimpleGrantedAuthority> authorities = new ArrayList<>();
                    if (user.getRoles() != null && !user.getRoles().isEmpty()) {
                        user.getRoles().forEach(r -> {
                            if (r.getName() != null) {
                                authorities.add(new SimpleGrantedAuthority(r.getName()));
                            }
                        });
                    } else {
                        authorities.add(new SimpleGrantedAuthority("ROLE_USER"));
                    }

                    com.wayfare.modules.admin.service.PermissionService permService = permissionServiceProvider.getIfAvailable();
                    if (permService != null) {
                        Set<String> perms = permService.getEffectivePermissionCodesByEmail(email);
                        if (perms != null) {
                            perms.forEach(p -> authorities.add(new SimpleGrantedAuthority(p)));
                        }
                    }

                    UsernamePasswordAuthenticationToken authentication =
                            new UsernamePasswordAuthenticationToken(email, null, authorities);
                    authentication.setDetails(new WebAuthenticationDetailsSource().buildDetails(request));
                    SecurityContextHolder.getContext().setAuthentication(authentication);
                }
            }
        } catch (Exception ex) {
            log.error("Không thể xác thực người dùng trong Security Context: {}", ex.getMessage());
        }

        filterChain.doFilter(request, response);
    }

    private boolean isActive(User user) {
        return !Boolean.TRUE.equals(user.getIsLocked()) && !"LOCKED".equalsIgnoreCase(user.getStatus());
    }

    private boolean issuedBeforeInvalidation(String jwt, User user) {
        if (user.getTokenInvalidBefore() == null) {
            return false;
        }
        Date issuedAt = tokenProvider.getIssuedAt(jwt);
        if (issuedAt == null) {
            return true;
        }
        return issuedAt.toInstant().isBefore(user.getTokenInvalidBefore().atZone(ZoneId.systemDefault()).toInstant());
    }

    private String getJwtFromRequest(HttpServletRequest request) {
        String bearerToken = request.getHeader("Authorization");
        if (StringUtils.hasText(bearerToken) && bearerToken.startsWith("Bearer ")) {
            return bearerToken.substring(7);
        }
        return null;
    }
}
