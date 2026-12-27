package com.faf.jiggly.pocket.adapter.in.http;

import com.faf.jiggly.pocket.domain.usecase.FileValidator;
import com.faf.jiggly.pocket.domain.usecase.TwoFactorService;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.tomcat.util.http.InvalidParameterException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;

/**
 * Turns every exception into a short {"error": "..."} JSON body with the right status.
 * Never returns stack traces, exception class names or library exception messages.
 *
 * <p>Client errors (4xx: the request was wrong) are logged as one WARN line without a stack trace, and never
 * with the rejected input or the exception message (it may contain that input). Only real server errors
 * (5xx: our bug or an outage) are logged with the full stack trace.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /*
     * Deterministic validation errors. Bean Validation returns the violations in no fixed order (they are kept
     * in a HashSet), so "the first error" used to change between identical requests. ZAP read that as a
     * response that depends on the injected SQL (a false positive for SQL injection). Now the errors are
     * sorted: first by field (email, password, description, code, then any other field by name), then by
     * constraint (missing value, then length, then format), then by message. Same input -> same response.
     */
    private static final List<String> FIELD_ORDER = List.of("email", "password", "description", "code");
    private static final List<String> CONSTRAINT_ORDER = List.of("NotNull", "NotBlank", "Size", "Pattern", "Email");

    private record Violation(String field, String constraint, String message) {}

    private static final Comparator<Violation> FIXED_ORDER = Comparator
            .comparingInt((Violation v) -> rank(FIELD_ORDER, v.field()))
            .thenComparing(Violation::field)
            .thenComparingInt(v -> rank(CONSTRAINT_ORDER, v.constraint()))
            .thenComparing(Violation::constraint)
            .thenComparing(Violation::message);

    /** Position in the list; unknown values go after all known ones. */
    private static int rank(List<String> order, String value) {
        var index = order.indexOf(value);
        return index >= 0 ? index : order.size();
    }

    private static String firstMessage(Stream<Violation> violations) {
        return violations.sorted(FIXED_ORDER).findFirst().map(Violation::message).orElse("Invalid input");
    }

    private static Violation violation(String field, MessageSourceResolvable error) {
        return new Violation(Objects.toString(field, ""), constraintName(error),
                Objects.toString(error.getDefaultMessage(), "Invalid input"));
    }

    /** The plain constraint name ("Size", "Email", ...): the last, least specific code Spring gives an error. */
    private static String constraintName(MessageSourceResolvable error) {
        var codes = error.getCodes();
        return codes == null || codes.length == 0 ? "" : Objects.toString(codes[codes.length - 1], "");
    }

    /** @Valid on a JSON body failed. The message comes from our own annotations, not from user input. */
    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, String>> invalidBody(MethodArgumentNotValidException e, HttpServletRequest request) {
        var message = firstMessage(e.getBindingResult().getFieldErrors().stream()
                .map(error -> violation(error.getField(), error)));
        return clientError(HttpStatus.BAD_REQUEST, message, e, request);
    }

    /** A constraint on a request parameter failed (e.g. description too long). */
    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<Map<String, String>> invalidParameter(HandlerMethodValidationException e, HttpServletRequest request) {
        var message = firstMessage(e.getParameterValidationResults().stream()
                .flatMap(result -> result.getResolvableErrors().stream()
                        .map(error -> violation(result.getMethodParameter().getParameterName(), error))));
        return clientError(HttpStatus.BAD_REQUEST, message, e, request);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<Map<String, String>> unreadableBody(HttpMessageNotReadableException e, HttpServletRequest request) {
        return clientError(HttpStatus.BAD_REQUEST, "Malformed request body", e, request);
    }

    /** More specific than MultipartException below, so a too-large upload keeps its 413. */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<Map<String, String>> tooLarge(MaxUploadSizeExceededException e, HttpServletRequest request) {
        return clientError(HttpStatus.CONTENT_TOO_LARGE, "File is too large", e, request);
    }

    /**
     * Broken or missing multipart data: not a multipart request at all, an unparseable body ("Stream ended
     * unexpectedly", "Invalid content disposition format"), a file name Tomcat refuses (e.g. with a NUL byte),
     * or a missing "file" part. All of these are the client's fault: 400, never 500.
     */
    @ExceptionHandler({MultipartException.class,
            MissingServletRequestPartException.class,
            MissingServletRequestParameterException.class})
    public ResponseEntity<Map<String, String>> badMultipart(Exception e, HttpServletRequest request) {
        return clientError(HttpStatus.BAD_REQUEST, "Bad request", e, request);
    }

    /** 2FA setup while 2FA is already on. */
    @ExceptionHandler(TwoFactorService.AlreadyEnabledException.class)
    public ResponseEntity<Map<String, String>> twoFactorAlreadyEnabled(TwoFactorService.AlreadyEnabledException e,
                                                                      HttpServletRequest request) {
        return clientError(HttpStatus.CONFLICT, e.getMessage(), e, request);   // our own fixed message
    }

    /** 2FA disable while 2FA is off. */
    @ExceptionHandler(TwoFactorService.NotEnabledException.class)
    public ResponseEntity<Map<String, String>> twoFactorNotEnabled(TwoFactorService.NotEnabledException e,
                                                                  HttpServletRequest request) {
        return clientError(HttpStatus.CONFLICT, e.getMessage(), e, request);
    }

    /** 2FA disable with a wrong password or code: one fixed message for both. */
    @ExceptionHandler(TwoFactorService.WrongPasswordOrCodeException.class)
    public ResponseEntity<Map<String, String>> wrongPasswordOrCode(TwoFactorService.WrongPasswordOrCodeException e,
                                                                  HttpServletRequest request) {
        return clientError(HttpStatus.UNAUTHORIZED, e.getMessage(), e, request);
    }

    /** Wrong 2FA code, or nothing to confirm. Fixed messages, never the code or the secret. */
    @ExceptionHandler(TwoFactorService.InvalidCodeException.class)
    public ResponseEntity<Map<String, String>> invalidTwoFactorCode(TwoFactorService.InvalidCodeException e,
                                                                   HttpServletRequest request) {
        return clientError(HttpStatus.BAD_REQUEST, e.getMessage(), e, request);
    }

    @ExceptionHandler(FileValidator.InvalidFileException.class)
    public ResponseEntity<Map<String, String>> invalidFile(FileValidator.InvalidFileException e, HttpServletRequest request) {
        return clientError(HttpStatusCode.valueOf(e.status()), e.getMessage(), e, request);   // our own fixed messages
    }

    /** The second layer (@PreAuthorize) refused: same answer as from SecurityConfig, never a 500. */
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<Map<String, String>> accessDenied(AccessDeniedException e, HttpServletRequest request) {
        return clientError(HttpStatus.FORBIDDEN, "Forbidden", e, request);
    }

    /** A parameter of the wrong type, e.g. ?page=abc. */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<Map<String, String>> wrongType(MethodArgumentTypeMismatchException e, HttpServletRequest request) {
        return clientError(HttpStatus.BAD_REQUEST, "Bad request", e, request);
    }

    /** Tomcat can't read the parameters at all, e.g. "?=" (a value without a name). Found by the ZAP scan as a 500. */
    @ExceptionHandler(InvalidParameterException.class)
    public ResponseEntity<Map<String, String>> brokenParameters(InvalidParameterException e, HttpServletRequest request) {
        return clientError(HttpStatus.BAD_REQUEST, "Bad request", e, request);
    }

    /** Everything else. Spring's own web exceptions (404, 405, 415, ...) keep their status. */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<Map<String, String>> unexpected(Exception e, HttpServletRequest request) {
        if (e instanceof ErrorResponse known && !known.getStatusCode().is5xxServerError()) {
            var status = known.getStatusCode();
            var reason = HttpStatus.resolve(status.value());
            return clientError(status, reason != null ? reason.getReasonPhrase() : "Request failed", e, request);
        }
        LOG.error("Unhandled exception on {} {}", oneLine(request.getMethod()), oneLine(request.getRequestURI()), e);   // full details only in the server log
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "Internal server error");
    }

    /** One WARN line: status, method, path and the exception type. No stack trace, no input, no exception message. */
    private static ResponseEntity<Map<String, String>> clientError(HttpStatusCode status, String message,
                                                                   Exception e, HttpServletRequest request) {
        LOG.warn("Client error {} on {} {}: {}", status.value(), oneLine(request.getMethod()),
                oneLine(request.getRequestURI()), e.getClass().getSimpleName());
        return error(status, message);
    }

    /**
     * For values from the request that go into the log: no line breaks, so nobody can write a fake log line
     * (log injection). Tomcat and Spring Security already refuse such requests; this is the second layer.
     * Two plain replace calls on purpose: CodeQL doesn't recognize a regex like [\\r\\n] as protection.
     */
    private static String oneLine(String value) {
        return value == null ? "" : value.replace("\r", "_").replace("\n", "_");
    }

    /**
     * Always JSON, whatever the client asked for in its Accept header. Without the fixed content type Spring looks
     * for a format the client accepts, finds none (e.g. "Accept: image/png") and this handler itself fails: a wrong
     * 2FA code or a refused upload became a 500 with a stack trace in the log (found by the ZAP scan).
     */
    private static ResponseEntity<Map<String, String>> error(HttpStatusCode status, String message) {
        return ResponseEntity.status(status).contentType(MediaType.APPLICATION_JSON).body(Map.of("error", message));
    }
}
