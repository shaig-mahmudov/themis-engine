package com.themis.engine.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Enforces HTTP {@code Idempotency-Key} deduplication on mutating {@code POST /api/**} requests.
 * Requests without {@code Idempotency-Key} pass through untouched with zero buffering overhead.
 */
public class IdempotencyFilter extends OncePerRequestFilter {

    public static final String HEADER_IDEMPOTENCY_KEY = "Idempotency-Key";
    public static final String HEADER_IDEMPOTENT_REPLAYED = "Idempotent-Replayed";

    private static final Pattern SAFE_KEY_PATTERN = Pattern.compile("^[A-Za-z0-9._:-]{1,128}$");
    private static final HexFormat HEX = HexFormat.of();

    private final IdempotencyBackend idempotencyBackend;
    private final ObjectMapper objectMapper;

    public IdempotencyFilter(IdempotencyBackend idempotencyBackend, ObjectMapper objectMapper) {
        if (idempotencyBackend == null) {
            throw new IllegalArgumentException("IdempotencyBackend cannot be null");
        }
        if (objectMapper == null) {
            throw new IllegalArgumentException("ObjectMapper cannot be null");
        }
        this.idempotencyBackend = idempotencyBackend;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!"POST".equalsIgnoreCase(request.getMethod())) {
            return true;
        }
        String path = PublicEndpointMatcher.normalizedPath(request);
        if (!path.startsWith("/api/")) {
            return true;
        }
        return request.getHeader(HEADER_IDEMPOTENCY_KEY) == null;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {
        String rawKey = request.getHeader(HEADER_IDEMPOTENCY_KEY);
        String idempotencyKey = rawKey != null ? rawKey.trim() : "";
        if (!SAFE_KEY_PATTERN.matcher(idempotencyKey).matches()) {
            writeErrorResponse(
                response,
                HttpStatus.BAD_REQUEST,
                "Bad Request",
                "Invalid Idempotency-Key header: must be 1-128 characters matching [A-Za-z0-9._:-]."
            );
            return;
        }

        // Capture query parameters before reading the body stream (safe for MockMvc .param() and servlet requests).
        Map<String, String[]> paramMap = request.getParameterMap();
        String rawQuery = request.getQueryString();
        byte[] requestBody = request.getInputStream().readAllBytes();
        HttpServletRequest wrappedRequest = new CachedBodyHttpServletRequest(request, requestBody);

        String path = PublicEndpointMatcher.normalizedPath(request);
        String method = request.getMethod().toUpperCase(Locale.ROOT);
        String fingerprint = computeFingerprint(method, path, rawQuery, paramMap, requestBody);
        String principal = Optional.ofNullable(SecurityContextHolder.getContext().getAuthentication())
            .map(Authentication::getName)
            .filter(name -> !name.isBlank())
            .orElse("anonymous");
        String compositeKey = principal + ":" + method + ":" + path + ":" + idempotencyKey;

        IdempotencyBackend.AcquisitionResult acquisition = idempotencyBackend.tryAcquire(compositeKey, fingerprint);
        switch (acquisition) {
            case IdempotencyBackend.AcquisitionResult.FingerprintMismatch ignored -> writeErrorResponse(
                response,
                HttpStatus.CONFLICT,
                "Conflict",
                "Idempotency-Key was already used with a different request payload or parameters."
            );
            case IdempotencyBackend.AcquisitionResult.InProgressConflict ignored -> writeErrorResponse(
                response,
                HttpStatus.CONFLICT,
                "Conflict",
                "A request with this Idempotency-Key is currently in progress."
            );
            case IdempotencyBackend.AcquisitionResult.Replay replay -> writeReplayedResponse(response, replay.record());
            case IdempotencyBackend.AcquisitionResult.Acquired ignored -> executeAndStore(
                wrappedRequest,
                response,
                filterChain,
                compositeKey,
                fingerprint
            );
        }
    }

    private void executeAndStore(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain,
        String compositeKey,
        String fingerprint
    ) throws ServletException, IOException {
        ContentCachingResponseWrapper wrappedResponse = new ContentCachingResponseWrapper(response);
        try {
            filterChain.doFilter(request, wrappedResponse);
            int status = wrappedResponse.getStatus();
            if (status >= 200 && status < 300) {
                idempotencyBackend.complete(
                    compositeKey,
                    fingerprint,
                    status,
                    wrappedResponse.getContentType(),
                    wrappedResponse.getHeader(HttpHeaders.ETAG),
                    wrappedResponse.getContentAsByteArray()
                );
            } else {
                idempotencyBackend.release(compositeKey);
            }
            wrappedResponse.copyBodyToResponse();
        } catch (Throwable ex) {
            idempotencyBackend.release(compositeKey);
            throw ex;
        }
    }

    private void writeReplayedResponse(HttpServletResponse response, IdempotencyRecord record) throws IOException {
        response.setStatus(record.httpStatus());
        if (record.contentType() != null && !record.contentType().isBlank()) {
            response.setContentType(record.contentType());
        }
        if (record.etag() != null && !record.etag().isBlank()) {
            response.setHeader(HttpHeaders.ETAG, record.etag());
        }
        response.setHeader(HEADER_IDEMPOTENT_REPLAYED, "true");
        byte[] body = record.body();
        if (body.length > 0) {
            response.getOutputStream().write(body);
        }
    }

    private static String computeFingerprint(
        String method,
        String path,
        String rawQuery,
        Map<String, String[]> paramMap,
        byte[] body
    ) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(method.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            digest.update(path.getBytes(StandardCharsets.UTF_8));
            digest.update((byte) '\n');
            if (rawQuery != null) {
                digest.update(rawQuery.getBytes(StandardCharsets.UTF_8));
            }
            digest.update((byte) '\n');
            if (paramMap != null && !paramMap.isEmpty()) {
                TreeMap<String, String[]> sorted = new TreeMap<>(paramMap);
                for (Map.Entry<String, String[]> entry : sorted.entrySet()) {
                    digest.update(entry.getKey().getBytes(StandardCharsets.UTF_8));
                    digest.update((byte) '=');
                    if (entry.getValue() != null) {
                        String[] values = entry.getValue().clone();
                        Arrays.sort(values);
                        for (String val : values) {
                            digest.update(val.getBytes(StandardCharsets.UTF_8));
                            digest.update((byte) ',');
                        }
                    }
                    digest.update((byte) '&');
                }
            }
            digest.update((byte) '\n');
            digest.update(body);
            return HEX.formatHex(digest.digest());
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
        }
    }

    private void writeErrorResponse(
        HttpServletResponse response,
        HttpStatus status,
        String error,
        String message
    ) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        SecurityErrorBody body = SecurityErrorBody.of(status.value(), error, message);
        objectMapper.writeValue(response.getWriter(), body);
    }

    private static final class CachedBodyHttpServletRequest extends HttpServletRequestWrapper {
        private final byte[] body;

        private CachedBodyHttpServletRequest(HttpServletRequest request, byte[] body) {
            super(request);
            this.body = body;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream bais = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public boolean isFinished() {
                    return bais.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener readListener) {
                    // Synchronous in-memory buffer
                }

                @Override
                public int read() {
                    return bais.read();
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            return new BufferedReader(new InputStreamReader(getInputStream(), StandardCharsets.UTF_8));
        }
    }
}
