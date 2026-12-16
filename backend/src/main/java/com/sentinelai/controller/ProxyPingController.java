package com.sentinelai.controller;

import com.sentinelai.dto.ProxyPingResponse;
import com.sentinelai.security.AuthenticatedDepartment;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Minimal diagnostic endpoint confirming API-key authentication on the proxy path.
 */
@RestController
@RequestMapping("/api/v1/proxy")
public class ProxyPingController {

    @GetMapping("/ping")
    public ProxyPingResponse ping(@AuthenticationPrincipal AuthenticatedDepartment principal) {
        return new ProxyPingResponse(
                principal.departmentId(),
                principal.departmentName(),
                principal.rpmLimit(),
                "ok"
        );
    }
}
