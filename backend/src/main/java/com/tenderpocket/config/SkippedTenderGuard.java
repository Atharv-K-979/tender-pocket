package com.tenderpocket.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tenderpocket.repositories.TenderApprovalRepository;
import com.tenderpocket.repositories.TenderRepository;
import com.tenderpocket.services.TenderCancelService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.HandlerMapping;

import java.util.List;
import java.util.Map;

/**
 * A skipped (cancelled) tender is closed: every change to it is refused until Admin brings it back.
 * Reading it, commenting on it, its cancel requests, deleting it and Admin's restore stay open.
 */
@Component
public class SkippedTenderGuard implements HandlerInterceptor {

    /** Paths (after the tender ID) that stay open on a skipped tender. */
    private static final List<String> ALLOWED_SUFFIXES = List.of(
            "/cancel-request", "/restore", "/comments", "/workflow-comments");

    @Autowired private TenderRepository tenderRepository;
    @Autowired private TenderApprovalRepository approvalRepository;

    private final ObjectMapper mapper = new ObjectMapper();

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        String method = request.getMethod();
        if ("GET".equals(method) || "HEAD".equals(method) || "OPTIONS".equals(method)) return true;
        String uri = request.getRequestURI();
        if (!uri.startsWith("/api/tenders/") && !uri.startsWith("/api/v2/workflow/") && !uri.startsWith("/api/approvals/")) {
            return true;
        }
        for (String suffix : ALLOWED_SUFFIXES) {
            if (uri.endsWith(suffix)) return true;
        }

        @SuppressWarnings("unchecked")
        Map<String, String> vars = (Map<String, String>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (vars == null || vars.isEmpty()) return true;

        String tenderId = vars.containsKey("tenderId") ? vars.get("tenderId") : vars.get("id");
        if (tenderId == null && vars.containsKey("approvalId") && uri.startsWith("/api/approvals/")) {
            try {
                tenderId = approvalRepository.findById(Long.valueOf(vars.get("approvalId")))
                        .map(a -> a.getTenderId()).orElse(null);
            } catch (NumberFormatException ignored) {
                return true;
            }
        }
        if (tenderId == null || tenderId.isBlank()) return true;
        // Deleting a tender is its own action (MIS Team) and stays as it was.
        if ("DELETE".equals(method) && uri.matches("^/api/tenders/[^/]+/?$")) return true;

        boolean skipped = tenderRepository.findById(tenderId).map(TenderCancelService::isSkipped).orElse(false);
        if (!skipped) return true;

        response.setStatus(409);
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        response.getWriter().write(mapper.writeValueAsString(Map.of(
                "success", false,
                "skipped", true,
                "error", "This tender is cancelled (tagged Skipped). Only Admin can bring it back before any further work.")));
        return false;
    }
}
