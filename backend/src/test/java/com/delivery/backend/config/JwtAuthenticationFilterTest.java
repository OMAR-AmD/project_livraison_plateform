package com.delivery.backend.config;

import com.delivery.backend.modules.auth.JwtService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetailsService;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * The JWT is accepted from the Authorization header only. In particular the
 * SSE stream is consumed with fetch() + Bearer header, so a token must never be
 * read from ?token= (URLs leak through logs, browser history and Referer).
 */
class JwtAuthenticationFilterTest {

    private final JwtService jwtService = mock(JwtService.class);
    private final UserDetailsService users = mock(UserDetailsService.class);
    private final JwtAuthenticationFilter filter = new JwtAuthenticationFilter(jwtService, users);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    @DisplayName("a ?token= query parameter is ignored, even on the SSE stream path")
    void queryTokenIsNeverAccepted() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/notifications/stream");
        request.setParameter("token", "eyJleaked-in-url.sig");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> { });

        verifyNoInteractions(jwtService, users);
        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    @DisplayName("a valid Bearer header authenticates the request")
    void bearerHeaderAuthenticates() throws Exception {
        String token = "valid.jwt.token";
        var principal = new User("admin@swift.com", "x", List.of());
        when(jwtService.extractUsername(token)).thenReturn("admin@swift.com");
        when(users.loadUserByUsername("admin@swift.com")).thenReturn(principal);
        when(jwtService.isTokenValid(token, principal)).thenReturn(true);

        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/notifications/stream");
        request.addHeader("Authorization", "Bearer " + token);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> {
            var auth = SecurityContextHolder.getContext().getAuthentication();
            assertEquals(principal, auth.getPrincipal());
        });

        verify(jwtService).extractUsername(token);
    }

    @Test
    @DisplayName("an invalid Bearer token leaves the request unauthenticated")
    void invalidBearerStaysAnonymous() throws Exception {
        when(jwtService.extractUsername("bad.token")).thenThrow(new RuntimeException("bad signature"));
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/notifications/stream");
        request.addHeader("Authorization", "Bearer bad.token");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> { });

        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
