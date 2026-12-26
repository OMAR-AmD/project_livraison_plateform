package com.delivery.backend.config;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RequestIdFilterTest {

    private final RequestIdFilter filter = new RequestIdFilter();

    @Test
    @DisplayName("a safe caller-supplied X-Request-Id is reused and echoed")
    void reusesSafeId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER, "req-abc_123");
        MockHttpServletResponse response = new MockHttpServletResponse();
        AtomicReference<String> during = new AtomicReference<>();
        filter.doFilter(request, response, (req, res) -> during.set(MDC.get(RequestIdFilter.MDC_KEY)));

        assertEquals("req-abc_123", response.getHeader(RequestIdFilter.HEADER));
        assertEquals("req-abc_123", during.get());
        assertNull(MDC.get(RequestIdFilter.MDC_KEY), "MDC cleared after the request");
    }

    @Test
    @DisplayName("a missing or unsafe X-Request-Id is replaced by a generated UUID")
    void generatesId() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader(RequestIdFilter.HEADER, "bad\nvalue");
        MockHttpServletResponse response = new MockHttpServletResponse();
        filter.doFilter(request, response, (req, res) -> { });

        String generated = response.getHeader(RequestIdFilter.HEADER);
        assertNotNull(generated);
        assertTrue(generated.matches("[0-9a-f-]{36}"));
    }
}
