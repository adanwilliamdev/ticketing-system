package com.ticketing.api;

import com.ticketing.exception.TooManyRequestsException;
import tools.jackson.databind.DatabindException;
import com.ticketing.dto.ErrorBody;
import com.ticketing.exception.BusinessException;
import com.ticketing.exception.ErrorCode;
import com.ticketing.exception.DuplicatePaymentException;
import com.ticketing.exception.ResourceNotFoundException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/** Respostas de erro padronizadas da API: {timestamp, status, error, message, details?, code?}. */
@RestControllerAdvice(basePackages = "com.ticketing.api")
public class ApiExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(ApiExceptionHandler.class);

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<ErrorBody> notFound(ResourceNotFoundException ex) {
        log.warn("Resource not found: {}", ex.getMessage());
        return body(HttpStatus.NOT_FOUND, ex.getMessage(), ex.code(), null);
    }

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ErrorBody> business(BusinessException ex) {
        log.warn("Business error: {}", ex.getMessage());
        return body(HttpStatus.BAD_REQUEST, ex.getMessage(), ex.code(), null);
    }

    @ExceptionHandler(TooManyRequestsException.class)
    public ResponseEntity<ErrorBody> tooMany(TooManyRequestsException ex) {
        return body(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage(), ex.code(), null);
    }

    @ExceptionHandler(DuplicatePaymentException.class)
    public ResponseEntity<ErrorBody> duplicatePayment(DuplicatePaymentException ex) {
        log.warn("Duplicate payment: {}", ex.getMessage());
        return body(HttpStatus.CONFLICT, ex.getMessage(), ex.code(), null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorBody> invalidBody(MethodArgumentNotValidException ex) {
        Map<String, String> details = new LinkedHashMap<>();
        for (FieldError error : ex.getBindingResult().getFieldErrors()) {
            details.putIfAbsent(error.getField(), error.getDefaultMessage());
        }
        return body(HttpStatus.BAD_REQUEST, "Validation failed", null, details);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorBody> unreadable(HttpMessageNotReadableException ex) {
        String field = "body";
        String message = "Malformed JSON request";
        if (ex.getCause() instanceof DatabindException mapping && !mapping.getPath().isEmpty()) {
            field = mapping.getPath().get(mapping.getPath().size() - 1).getPropertyName();
            message = "Invalid value";
        }
        return body(HttpStatus.BAD_REQUEST, "Validation failed", null, Map.of(String.valueOf(field), message));
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ErrorBody> typeMismatch(MethodArgumentTypeMismatchException ex) {
        return body(HttpStatus.BAD_REQUEST, "Validation failed", null, Map.of(ex.getName(), "Invalid value"));
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorBody> unexpected(Exception ex) {
        // Exceções do próprio Spring MVC (405, 415, ...) já carregam o status correto.
        if (ex instanceof ErrorResponse errorResponse) {
            HttpStatusCode status = errorResponse.getStatusCode();
            return body(status, HttpStatus.valueOf(status.value()).getReasonPhrase(), null, null);
        }
        log.error("Unexpected error", ex);
        return body(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred", null, null);
    }

    private static ResponseEntity<ErrorBody> body(HttpStatusCode status, String message, ErrorCode code,
                                                  Map<String, String> details) {
        String reason = HttpStatus.valueOf(status.value()).getReasonPhrase();
        ErrorBody error = new ErrorBody(Instant.now().toString(), status.value(), reason, message,
                details == null || details.isEmpty() ? null : details,
                code == null ? null : code.name());
        return ResponseEntity.status(status).body(error);
    }
}
