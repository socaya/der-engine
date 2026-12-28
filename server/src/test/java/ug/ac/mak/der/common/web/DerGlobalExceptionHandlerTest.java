package ug.ac.mak.der.common.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.NoSuchElementException;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

class DerGlobalExceptionHandlerTest {

    private final DerGlobalExceptionHandler handler = new DerGlobalExceptionHandler();

    @Test
    void unreadableBodyReturns400WithoutLeakingParserDetails() {
        final ResponseEntity<Map<String, Object>> res = handler.handleUnreadableBody(
                new HttpMessageNotReadableException("com.fasterxml.jackson.core.JsonParseException: internal",
                        (org.springframework.http.HttpInputMessage) null));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("httpStatusCode", 400);
        assertThat(res.getBody()).containsEntry("status", "ERROR");
        assertThat(res.getBody()).containsEntry("errorCode", "E1001");
        assertThat(res.getBody().get("message").toString()).doesNotContain("fasterxml");
    }

    @Test
    void missingParamReturns400WithParameterName() {
        final ResponseEntity<Map<String, Object>> res = handler.handleMissingParameter(
                new MissingServletRequestParameterException("orgUnit", "String"));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("errorCode", "E1002");
        assertThat(res.getBody().get("message").toString()).contains("orgUnit");
    }

    @Test
    void typeMismatchReturns400WithParameterName() {
        final ResponseEntity<Map<String, Object>> res = handler.handleTypeMismatch(
                new MethodArgumentTypeMismatchException("abc", Integer.class, "pageSize", null, null));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(res.getBody()).containsEntry("errorCode", "E1003");
        assertThat(res.getBody().get("message").toString()).contains("pageSize");
    }

    @Test
    void illegalArgumentReturns400AndFallsBackWhenBlank() {
        final ResponseEntity<Map<String, Object>> explicit = handler.handleIllegalArgument(
                new IllegalArgumentException("unknown status"));
        assertThat(explicit.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(explicit.getBody()).containsEntry("message", "unknown status");

        final ResponseEntity<Map<String, Object>> blank = handler.handleIllegalArgument(
                new IllegalArgumentException("   "));
        assertThat(blank.getBody()).containsEntry("message", "Invalid request argument");
    }

    @Test
    void oversizedUploadReturns413() {
        final ResponseEntity<Map<String, Object>> res = handler.handlePayloadTooLarge(
                new MaxUploadSizeExceededException(50_000_000L));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.PAYLOAD_TOO_LARGE);
        assertThat(res.getBody()).containsEntry("httpStatusCode", 413);
        assertThat(res.getBody()).containsEntry("errorCode", "E1005");
    }

    @Test
    void notFoundReturns404() {
        final ResponseEntity<Map<String, Object>> res = handler.handleNotFound(
                new NoSuchElementException("Event not found"));

        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(res.getBody()).containsEntry("httpStatusCode", 404);
        assertThat(res.getBody()).containsEntry("errorCode", "E1006");
        assertThat(res.getBody()).containsEntry("message", "Event not found");
    }
}
