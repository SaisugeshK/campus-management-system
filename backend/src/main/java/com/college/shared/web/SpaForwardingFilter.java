package com.college.shared.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

/**
 * Serves the React shell for browser route refreshes (e.g. GET /students/123) so the app works from one URL.
 * Only GET requests for extension-less paths that accept HTML are forwarded; APIs, management endpoints,
 * file downloads and missing assets are never answered with HTML.
 */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 10)
public class SpaForwardingFilter extends OncePerRequestFilter {

    private static final List<String> EXCLUDED_PREFIXES = List.of(
            "/api/", "/management", "/swagger-ui", "/v3/", "/assets/", "/files/", "/error");

    private final boolean shellPresent = new ClassPathResource("static/index.html").exists();

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        if (!shellPresent || !"GET".equals(request.getMethod())) return true;
        String path = request.getRequestURI().substring(request.getContextPath().length());
        if (path.equals("/") || path.equals("/index.html")) return true;
        for (String prefix : EXCLUDED_PREFIXES) {
            if (path.startsWith(prefix) || path.equals(prefix.replaceAll("/$", ""))) return true;
        }
        String last = path.substring(path.lastIndexOf('/') + 1);
        if (last.contains(".")) return true; // looks like a file: let the resource handler return 404 if missing
        String accept = request.getHeader("Accept");
        return accept == null || !(accept.contains("text/html") || accept.contains("*/*"));
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        response.setHeader("Cache-Control", "no-cache");
        request.getRequestDispatcher("/index.html").forward(request, response);
    }
}
