package com.coldchain.shared.exception;

import com.coldchain.shared.config.web.i18n.Messages;
import com.coldchain.shared.infrastructure.RequestTrace;
import java.net.URI;
import java.time.Clock;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.stereotype.Component;

@Component
public class ProblemDetails {

    private final Messages messages;

    private final Clock clock;

    public ProblemDetails(Messages messages, Clock clock) {
        this.messages = messages;
        this.clock = clock;
    }

    public static HttpStatus statusOf(ErrorCategory category) {
        return switch (category) {
            case VALIDATION -> HttpStatus.BAD_REQUEST;
            case AUTHENTICATION -> HttpStatus.UNAUTHORIZED;
            case AUTHORIZATION -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case METHOD_NOT_ALLOWED -> HttpStatus.METHOD_NOT_ALLOWED;
            case NOT_ACCEPTABLE -> HttpStatus.NOT_ACCEPTABLE;
            case UNSUPPORTED_MEDIA_TYPE -> HttpStatus.UNSUPPORTED_MEDIA_TYPE;
            case CONFLICT -> HttpStatus.CONFLICT;
            case BUSINESS_RULE -> HttpStatus.UNPROCESSABLE_CONTENT;
            case RATE_LIMIT -> HttpStatus.TOO_MANY_REQUESTS;
            case INTEGRATION -> HttpStatus.BAD_GATEWAY;
            case INTERNAL -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    public ProblemDetail describe(ErrorCode errorCode, String detail, String path) {
        HttpStatus status = statusOf(errorCode.category());
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setType(ProblemType.from(errorCode.messageKey()));
        String title = messages.of(errorCode.messageKey(), errorCode.title());
        problem.setTitle(title);
        problem.setDetail(detail == null ? title : detail);
        problem.setInstance(URI.create(path));
        problem.setProperty("errorCode", errorCode.name());
        problem.setProperty("messageKey", errorCode.messageKey());
        problem.setProperty("category", errorCode.category().name());
        problem.setProperty("timestamp", clock.instant());
        problem.setProperty("traceId", RequestTrace.current());
        return problem;
    }

    public ProblemDetail describe(ErrorCode errorCode, String detail, String path, List<FieldError> fieldErrors) {
        ProblemDetail problem = describe(errorCode, detail, path);
        problem.setProperty("errors", fieldErrors);
        return problem;
    }
}
