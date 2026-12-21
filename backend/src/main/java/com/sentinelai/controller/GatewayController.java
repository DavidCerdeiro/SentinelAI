package com.sentinelai.controller;

import com.sentinelai.dto.GatewayRequest;
import com.sentinelai.dto.GatewayResponse;
import com.sentinelai.security.AuthenticatedDepartment;
import com.sentinelai.service.GatewayService;
import jakarta.validation.Valid;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * AI proxy completion endpoint.
 *
 * <p>Delegates the whole pipeline to {@link GatewayService}; this controller only maps HTTP and
 * validation concerns. The department and API key are always taken from the authenticated
 * {@link AuthenticatedDepartment} principal, never from the request body.</p>
 *
 * <p>Request and response bodies are never logged.</p>
 */
@RestController
@RequestMapping("/api/v1/proxy")
public class GatewayController {

    /** Response header carrying the resulting {@code QuotaStatus} name. */
    public static final String QUOTA_STATUS_HEADER = "X-Sentinel-Quota-Status";

    private final GatewayService gatewayService;

    public GatewayController(GatewayService gatewayService) {
        this.gatewayService = gatewayService;
    }

    /**
     * Proxies a single completion for the authenticated department.
     *
     * @param principal authenticated department resolved from the {@code X-API-Key} header
     * @param request   validated request containing the model code and raw prompt
     * @return {@code 200 OK} with the completion, cost, quota metadata, and
     * {@value #QUOTA_STATUS_HEADER} header
     */
    @PostMapping(
            path = "/completions",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<GatewayResponse> complete(
            @AuthenticationPrincipal AuthenticatedDepartment principal,
            @Valid @RequestBody GatewayRequest request) {
        GatewayResponse response = gatewayService.processCompletion(principal, request);
        return ResponseEntity.ok()
                .header(QUOTA_STATUS_HEADER, response.quota().status().name())
                .body(response);
    }
}
