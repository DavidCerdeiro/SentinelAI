package com.sentinelai.dto;

import java.util.UUID;

/**
 * Diagnostic response returned by the proxy ping endpoint.
 */
public record ProxyPingResponse(UUID departmentId,
                                String departmentName,
                                int rpmLimit,
                                String status) {
}
