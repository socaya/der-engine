package ug.ac.mak.der.common.web;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

/**
 * Global REST exception handler producing consistent, DHIS2-compatible JSON
 * error envelopes without leaking stack traces or internal class names.
 *
 * <p>Registered at {@link Ordered#LOWEST_PRECEDENCE} so controller-local
 * {@code @ExceptionHandler} methods always take precedence.</p>
 */
@RestControllerAdvice
@Order(Ordered.LOWEST_PRECEDENCE)
public class DerGlobalExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(DerGlobalExceptionHandler.class);

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, Object>> handleUnreadableBody(
            final HttpMessageNotReadableException ex) {
        LOG.debug("Rejected unreadable JSON request body: {}", ex.getMessage());
        return error(HttpStatus.BAD_REQUEST, "E1001", "Malformed or unreadable JSON request body");
    }

    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<Map<String, Object>> handleMissingParameter(
            final MissingServletRequestParameterException ex) {
        return error(HttpStatus.BAD_REQUEST, "E1002",
                "Required query parameter '" + ex.getParameterName() + "' is missing");
    }

    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, Object>> handleTypeMismatch(
            final MethodArgumentTypeMismatchException ex) {
        return error(HttpStatus.BAD_REQUEST, "E1003",
                "Invalid value for parameter '" + ex.getName() + "'");
    }

    @ExceptionHandler(IllegalArgumentException.class)
    public ResponseEntity<Map<String, Object>> handleIllegalArgument(
            final IllegalArgumentException ex) {
        final String msg = safeMessage(ex.getMessage(), "Invalid request argument");
        return error(HttpStatus.BAD_REQUEST, "E1004", msg);
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, Object>> handlePayloadTooLarge(
            final MaxUploadSizeExceededException ex) {
        LOG.warn("Rejected oversized multipart upload: {}", ex.getMessage());
        return error(HttpStatus.PAYLOAD_TOO_LARGE, "E1005",
                "Uploaded file exceeds the maximum permitted size");
    }

    @ExceptionHandler(NoSuchElementException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(
            final NoSuchElementException ex) {
        final String msg = safeMessage(ex.getMessage(), "Requested resource was not found");
        return error(HttpStatus.NOT_FOUND, "E1006", msg);
    }

    private static ResponseEntity<Map<String, Object>> error(
            final HttpStatus status,
            final String errorCode,
            final String message) {
        final Map<String, Object> body = new LinkedHashMap<>();
        body.put("httpStatus", status.getReasonPhrase());
        body.put("httpStatusCode", status.value());
        body.put("status", "ERROR");
        body.put("errorCode", errorCode);
        body.put("message", message);
        return ResponseEntity.status(status).body(body);
    }

    private static String safeMessage(final String raw, final String fallback) {
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        final String trimmed = raw.trim();
        return trimmed.length() > 240 ? trimmed.substring(0, 240) : trimmed;
    }
}
