package com.themis.engine.infrastructure.security;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Shared matcher defining unauthenticated public HTTP endpoints so authentication
 * and rate-limiting filters enforce identical exemptions.
 */
final class PublicEndpointMatcher {

    private PublicEndpointMatcher() {
    }

    static boolean isPublicPath(HttpServletRequest request, boolean openApiPublic) {
        String path = normalizedPath(request);
        if (path.equals("/actuator/health")
            || path.startsWith("/actuator/health/")
            || path.equals("/error")) {
            return true;
        }
        if (openApiPublic) {
            return path.equals("/v3/api-docs")
                || path.startsWith("/v3/api-docs/")
                || path.equals("/swagger-ui.html")
                || path.startsWith("/swagger-ui/");
        }
        return false;
    }

    static String normalizedPath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            return uri.substring(contextPath.length());
        }
        return uri;
    }
}
