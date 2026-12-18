package com.shady.lexicon.infrastructure.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * API-key authentication for service-to-service calls (X-Api-Key header).
 * Empty key list = dev mode (no check). Production: JWT/OAuth2 for end users
 * + API keys for tenants; see design doc. Tenant id comes from X-Tenant-Id
 * only after authentication in production (never trust it blindly).
 */
@Component
public class ApiKeyFilter extends OncePerRequestFilter {

    private final Set<String> apiKeys;

    public ApiKeyFilter(@Value("${lexicon.security.api-keys:}") String keys) {
        this.apiKeys = keys == null || keys.isBlank() ? Set.of()
                : Arrays.stream(keys.split(",")).map(String::trim)
                        .filter(s -> !s.isEmpty()).collect(Collectors.toSet());
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
                                    FilterChain chain) throws ServletException, IOException {
        String path = request.getRequestURI();
        if (!apiKeys.isEmpty() && path.startsWith("/api/")
                && !apiKeys.contains(request.getHeader("X-Api-Key"))) {
            response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
            response.setContentType("application/json");
            response.getWriter().write(
                    "{\"code\":\"UNAUTHORIZED\",\"message\":\"missing or invalid X-Api-Key\"}");
            return;
        }
        chain.doFilter(request, response);
    }
}
