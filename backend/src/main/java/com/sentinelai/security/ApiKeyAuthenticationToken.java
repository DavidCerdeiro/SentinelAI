package com.sentinelai.security;

import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;

import java.io.Serial;
import java.util.List;

/**
 * Authenticated token representing a request authenticated via a department API key.
 *
 * <p>Stores an {@link AuthenticatedDepartment} as principal and never retains the raw API key
 * or its hash as credentials.</p>
 */
public class ApiKeyAuthenticationToken extends AbstractAuthenticationToken {

    @Serial
    private static final long serialVersionUID = 1L;

    private final AuthenticatedDepartment principal;

    /**
     * Creates an authenticated token for the given department principal.
     *
     * @param principal authenticated department built from a valid active API key
     */
    public ApiKeyAuthenticationToken(AuthenticatedDepartment principal) {
        super(List.of(new SimpleGrantedAuthority("ROLE_DEPARTMENT")));
        if (principal == null) {
            throw new IllegalArgumentException("principal must not be null");
        }
        this.principal = principal;
        setAuthenticated(true);
    }

    @Override
    public Object getCredentials() {
        return null;
    }

    @Override
    public AuthenticatedDepartment getPrincipal() {
        return principal;
    }
}
