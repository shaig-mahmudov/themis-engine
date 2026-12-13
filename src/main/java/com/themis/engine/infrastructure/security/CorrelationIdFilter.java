package com.themis.engine.infrastructure.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Servlet filter that establishes a per-request correlation ID in SLF4J MDC and echoes
 * it via {@code X-Correlation-Id} across all responses, including early security/rate-limit rejections.
 */
public class CorrelationIdFilter extends OncePerRequestFilter {

    public static final String HEADER_CORRELATION_ID = "X-Correlation-Id";
    public static final String MDC_CORRELATION_ID = "correlationId";
    private static final Pattern SAFE_CORRELATION_ID = Pattern.compile("^[A-Za-z0-9._-]{1,128}$");

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        String incoming = request.getHeader(HEADER_CORRELATION_ID);
        String correlationId = (incoming != null && SAFE_CORRELATION_ID.matcher(incoming.trim()).matches())
            ? incoming.trim()
            : UUID.randomUUID().toString();

        response.setHeader(HEADER_CORRELATION_ID, correlationId);
        String previous = MDC.get(MDC_CORRELATION_ID);
        MDC.put(MDC_CORRELATION_ID, correlationId);
        try {
            filterChain.doFilter(request, response);
        } finally {
            if (previous == null) {
                MDC.remove(MDC_CORRELATION_ID);
            } else {
                MDC.put(MDC_CORRELATION_ID, previous);
            }
        }
    }
}
