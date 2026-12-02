package com.coldchain.shared.config.web.exception;

import com.coldchain.shared.exception.CoreErrorCode;
import com.coldchain.shared.exception.DomainException;
import com.coldchain.shared.exception.ErrorCategory;
import com.coldchain.shared.exception.ErrorCode;
import com.coldchain.shared.exception.FieldError;
import com.coldchain.shared.exception.ProblemDetails;
import com.coldchain.shared.exception.ProblemType;
import com.coldchain.shared.infrastructure.log.LogMessages;
import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final ProblemDetails problemDetails;

    public GlobalExceptionHandler(ProblemDetails problemDetails) {
        this.problemDetails = problemDetails;
    }

    @ExceptionHandler(DomainException.class)
    ResponseEntity<ProblemDetail> onDomainException(DomainException exception, HttpServletRequest request) {
        ProblemDetail problem = exception.fieldErrors().isEmpty()
                ? problemDetails.describe(exception.errorCode(), exception.getMessage(), request.getRequestURI())
                : problemDetails.describe(exception.errorCode(), exception.getMessage(),
                        request.getRequestURI(), exception.fieldErrors());
        return ResponseEntity.status(problem.getStatus()).body(problem);
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ProblemDetail> onAuthenticationFailure(AuthenticationException exception,
            HttpServletRequest request) {
        LOG.warn(LogMessages.DENIED_UNAUTHENTICATED, request.getMethod(), request.getRequestURI(),
                CoreErrorCode.NOT_AUTHENTICATED.messageKey());
        return respond(CoreErrorCode.NOT_AUTHENTICATED, exception.getMessage(), request);
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ProblemDetail> onAccessDenied(AccessDeniedException exception, HttpServletRequest request) {
        LOG.warn(LogMessages.DENIED_SCOPE, request.getMethod(), request.getRequestURI(),
                CoreErrorCode.NOT_AUTHORIZED.messageKey());
        return respond(CoreErrorCode.NOT_AUTHORIZED, exception.getMessage(), request);
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    ResponseEntity<ProblemDetail> onConcurrentModification(HttpServletRequest request) {
        return respond(CoreErrorCode.CONCURRENT_MODIFICATION, null, request);
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    ResponseEntity<ProblemDetail> onUntranslatedConstraint(DataIntegrityViolationException exception,
            HttpServletRequest request) {
        LOG.error(LogMessages.UNTRANSLATED_CONSTRAINT, exception.getMostSpecificCause().getMessage(), exception);
        return respond(CoreErrorCode.UNEXPECTED_FAILURE, null, request);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> onUnexpectedFailure(Exception exception, HttpServletRequest request) {
        LOG.error(LogMessages.UNEXPECTED_FAILURE, exception);
        return respond(CoreErrorCode.UNEXPECTED_FAILURE, null, request);
    }

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException exception,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        List<FieldError> fieldErrors = exception.getBindingResult().getFieldErrors().stream()
                .map(error -> new FieldError(error.getField(), error.getDefaultMessage()))
                .toList();
        ProblemDetail problem =
                problemDetails.describe(CoreErrorCode.VALIDATION_FAILED, null, pathOf(request), fieldErrors);
        return ResponseEntity.status(problem.getStatus()).body(problem);
    }

    @Override
    protected ResponseEntity<Object> handleExceptionInternal(Exception exception, Object body, HttpHeaders headers,
            HttpStatusCode status, WebRequest request) {
        if (status.is5xxServerError()) {
            LOG.error(LogMessages.UNEXPECTED_FAILURE, exception);
        }
        ProblemDetail problem = problemDetails.describe(frameworkRefusalOf(status), null, pathOf(request));
        return ResponseEntity.status(problem.getStatus()).headers(headers).body(problem);
    }

    private static ErrorCode frameworkRefusalOf(HttpStatusCode status) {
        return switch (HttpStatus.resolve(status.value())) {
            case NOT_FOUND -> CoreErrorCode.RESOURCE_NOT_FOUND;
            case METHOD_NOT_ALLOWED -> CoreErrorCode.METHOD_NOT_ALLOWED;
            case NOT_ACCEPTABLE -> CoreErrorCode.NOT_ACCEPTABLE;
            case UNSUPPORTED_MEDIA_TYPE -> CoreErrorCode.UNSUPPORTED_MEDIA_TYPE;
            case null, default -> status.is5xxServerError()
                    ? CoreErrorCode.UNEXPECTED_FAILURE
                    : CoreErrorCode.MALFORMED_REQUEST;
        };
    }

    private ResponseEntity<ProblemDetail> respond(ErrorCode errorCode, String detail, HttpServletRequest request) {
        ProblemDetail problem = problemDetails.describe(errorCode, detail, request.getRequestURI());
        return ResponseEntity.status(problem.getStatus()).body(problem);
    }

    private static String pathOf(WebRequest request) {
        return request.getDescription(false).replaceFirst("^uri=", "");
    }
}
