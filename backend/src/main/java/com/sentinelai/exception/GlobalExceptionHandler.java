package com.sentinelai.exception;

import java.util.List;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(
            MethodArgumentNotValidException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Request validation failed");
        problem.setTitle("Bad Request");

        // Solo nombres de campo y mensaje (nunca el rejectedValue para no filtrar posible PII)
        List<String> fields = ex.getBindingResult().getFieldErrors().stream()
                .map(error -> error.getField() + ": " + error.getDefaultMessage())
                .toList();
        problem.setProperty("errors", fields);

        return createResponseEntity(problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    @Override
    protected ResponseEntity<Object> handleTypeMismatch(
            TypeMismatchException ex,
            HttpHeaders headers,
            HttpStatusCode status,
            WebRequest request) {
        // Static detail only: never embed ex.getValue() or other rejected user input.
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.BAD_REQUEST,
                "Invalid parameter format");
        problem.setTitle("Bad Request");
        return createResponseEntity(problem, headers, HttpStatus.BAD_REQUEST, request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleDataIntegrityViolation(DataIntegrityViolationException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.CONFLICT,
                "Resource conflicts with existing data or database constraints");
        problem.setTitle("Conflict");
        return problem;
    }

    @ExceptionHandler(BudgetExceededException.class)
    public ProblemDetail handleBudgetExceeded(BudgetExceededException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.PAYMENT_REQUIRED,
                "Monthly budget exhausted for the authenticated department");
        problem.setTitle("Payment Required");

        // Solo metadatos numéricos seguros: nunca prompts, claves ni valores de campos rechazados
        problem.setProperty("quotaStatus", "EXCEEDED");
        problem.setProperty("currentSpent", ex.getCurrentSpent());
        problem.setProperty("monthlyBudget", ex.getMonthlyBudget());
        problem.setProperty("requestedAmount", ex.getRequestedAmount());
        problem.setProperty("usagePercentage", ex.getUsagePercentage());

        return problem;
    }

    @ExceptionHandler(ModelNotFoundException.class)
    public ProblemDetail handleModelNotFound(ModelNotFoundException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.NOT_FOUND,
                "The requested AI model is unknown or inactive");
        problem.setTitle("Not Found");
        return problem;
    }

    @ExceptionHandler(DepartmentNotFoundException.class)
    public ProblemDetail handleDepartmentNotFound(DepartmentNotFoundException ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.NOT_FOUND,
                "The authenticated department no longer exists");
        problem.setTitle("Not Found");
        return problem;
    }

    @ExceptionHandler(AiProviderException.class)
    public ProblemDetail handleAiProvider(AiProviderException ex) {
        HttpStatus status = ex.isTimeout() ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY;
        String detail = ex.isTimeout()
                ? "The AI provider did not respond in time"
                : "The AI provider request failed";

        // Nunca se exponen cabeceras, claves ni payloads del proveedor
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setTitle(status.getReasonPhrase());
        return problem;
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "An unexpected internal error occurred");
        problem.setTitle("Internal Server Error");
        return problem;
    }
}
