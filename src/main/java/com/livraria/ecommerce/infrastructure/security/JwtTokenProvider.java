package com.livraria.ecommerce.infrastructure.security;

import com.livraria.ecommerce.domain.model.user.User;
import com.livraria.ecommerce.infrastructure.security.UserSessionStore.TokenSession;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Date;
import java.util.Set;
import java.util.UUID;

@Component
public class JwtTokenProvider {

    private static final Logger log = LoggerFactory.getLogger(JwtTokenProvider.class);

    private final SecretKey key;
    private final long expirationSeconds;
    private final long refreshExpirationSeconds;

    public JwtTokenProvider(
            @Value("${app.security.jwt.secret}") String secret,
            @Value("${app.security.jwt.expiration-seconds:86400}") long expirationSeconds) {
        this.key = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
        this.expirationSeconds = expirationSeconds;
        this.refreshExpirationSeconds = expirationSeconds * 7; // Refresh token válido por 7x o access token
    }

    public String generateAccessToken(User user, Set<String> permissions, TokenSession session) {
        Date now = new Date();
        Date validity = new Date(now.getTime() + (expirationSeconds * 1000));

        return Jwts.builder()
                .subject(user.getEmail())
                .claim("user_id", user.getId().toString())
                .claim("tenant_id", user.getTenantId().toString())
                .claim("name", user.getName())
                .claim("role", user.getRole().name())
                .claim("permissions", new ArrayList<>(permissions))
                .claim("token_type", "ACCESS")
                .claim("sid", session.sessionId().toString())
                .claim("ver", session.version())
                .issuedAt(now)
                .expiration(validity)
                .signWith(key)
                .compact();
    }

    public String generateRefreshToken(User user, TokenSession session) {
        Date now = new Date();
        Date validity = new Date(now.getTime() + (refreshExpirationSeconds * 1000));

        return Jwts.builder()
                .subject(user.getEmail())
                .claim("user_id", user.getId().toString())
                .claim("tenant_id", user.getTenantId().toString())
                .claim("token_type", "REFRESH")
                .claim("sid", session.sessionId().toString())
                .claim("ver", session.version())
                .id(UUID.randomUUID().toString())
                .issuedAt(now)
                .expiration(validity)
                .signWith(key)
                .compact();
    }

    public boolean validateToken(String token) {
        try {
            Jwts.parser().verifyWith(key).build().parseSignedClaims(token);
            return true;
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("Token JWT inválido ou expirado: {}", e.getMessage());
            return false;
        }
    }

    /** O refresh token só serve para renovar o login; não autentica requisições. */
    public boolean isAccessToken(String token) {
        return "ACCESS".equals(getClaims(token).get("token_type", String.class));
    }

    public boolean isRefreshToken(String token) {
        return "REFRESH".equals(getClaims(token).get("token_type", String.class));
    }

    public TokenSession getSession(String token) {
        Claims claims = getClaims(token);
        String sessionId = claims.get("sid", String.class);
        Integer version = claims.get("ver", Integer.class);
        return new TokenSession(
                UUID.fromString(claims.get("user_id", String.class)),
                UUID.fromString(claims.get("tenant_id", String.class)),
                sessionId != null ? UUID.fromString(sessionId) : null,
                version != null ? version : 0);
    }

    public Claims getClaims(String token) {
        return Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload();
    }

    public long getExpirationSeconds() {
        return expirationSeconds;
    }

    public long getRefreshExpirationSeconds() {
        return refreshExpirationSeconds;
    }
}
