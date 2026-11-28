package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.usecase.FileValidator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

/**
 * Turns every exception into a short {"error": "..."} JSON body with the right status.
 * Never returns stack traces, exception class names or library exception messages.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** @Valid on a JSON body failed. The message comes from our own annotations, not from user input. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> invalidBody(MethodArgumentNotValidException e) {
        var message = e.getBindingResult().getFieldErrors().stream()
                .findFirst()
                .map(MessageSourceResolvable::getDefaultMessage)
                .orElse("Invalid input");
        return error(HttpStatus.BAD_REQUEST, message);
    }

    /** A constraint on a request parameter failed (e.g. description too long). */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<Map<String, String>> invalidParameter(HandlerMethodValidationException e) {
        var message = e.getAllErrors().stream()
                .findFirst()
                .map(MessageSourceResolvable::getDefaultMessage)
                .orElse("Invalid input");
        return error(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> unreadableBody() {
        return error(HttpStatus.BAD_REQUEST, "Malformed request body");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> tooLarge() {
        return error(HttpStatus.CONTENT_TOO_LARGE, "File is too large");
    }

    @ExceptionHandler(FileValidator.InvalidFileException.class)
    public ResponseEntity<Map<String, String>> invalidFile(FileValidator.InvalidFileException e) {
        return error(HttpStatusCode.valueOf(e.status()), e.getMessage());   // our own fixed messages
    }

    /** Everything else. Spring's own web exceptions (404, 405, 415, ...) keep their status. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> unexpected(Exception e) {
        if (e instanceof ErrorResponse known) {
            var status = known.getStatusCode();
            var reason = HttpStatus.resolve(status.value());
            return error(status, reason != null ? reason.getReasonPhrase() : "Request failed");
        }
        LOG.error("Unhandled exception", e);   // details only in the server log
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error");
    }

    private static ResponseEntity<Map<String, String>> error(HttpStatusCode status, String message) {
        return ResponseEntity.status(status).body(Map.of("error", message));
    }
}
