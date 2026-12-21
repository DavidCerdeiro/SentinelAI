package com.sentinelai.exception;

import org.junit.jupiter.api.Test;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Unit tests for the safe RFC 7807 mappings in {@link GlobalExceptionHandler}.
 */
class GlobalExceptionHandlerTest {

    /** Sensitive-looking rejected value that must never be echoed back to the client. */
    private static final String REJECTED_VALUE = "PII-12345678Z";

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void typeMismatchReturnsSafeBadRequestWithoutRejectedValue() {
        TypeMismatchException exception = new TypeMismatchException(REJECTED_VALUE, Integer.class);
        WebRequest request = new ServletWebRequest(new MockHttpServletRequest());

        ResponseEntity<Object> response = handler.handleTypeMismatch(
                exception,
                new HttpHeaders(),
                HttpStatus.BAD_REQUEST,
                request
        );

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertNotNull(response.getBody());
        ProblemDetail problem = (ProblemDetail) response.getBody();
        assertEquals(400, problem.getStatus());
        assertEquals("Bad Request", problem.getTitle());
        assertEquals("Invalid parameter format", problem.getDetail());
        assertFalse(problem.getDetail().contains(REJECTED_VALUE));
        assertFalse(problem.toString().contains(REJECTED_VALUE),
                "rejected user input must never appear in the ProblemDetail");
    }
}
