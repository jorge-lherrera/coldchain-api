package com.coldchain.shared.config.web.ratelimit;

import com.coldchain.shared.config.web.exception.ProblemErrorResponder;
import com.coldchain.shared.exception.CoreErrorCode;
import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.Principal;
import java.time.Duration;
import java.util.Map;
import java.util.function.Function;
import org.springframework.http.HttpHeaders;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.UrlPathHelper;

public class RateLimitFilter extends OncePerRequestFilter {

    private static final long MAXIMUM_TRACKED_CLIENTS = 100_000L;

    private static final UrlPathHelper PATHS = new UrlPathHelper();

    private final RequestMatcher limited;

    private final RateLimitProperties properties;

    private final int capacity;

    private final Function<HttpServletRequest, String> keyOf;

    private final ProblemErrorResponder responder;

    private final Cache<String, Bucket> buckets;

    public RateLimitFilter(RequestMatcher limited, RateLimitProperties properties,
            ClientAddress clientAddress, ProblemErrorResponder responder) {
        this(limited, properties, properties.capacity(),
                request -> clientAddress.of(request) + " " + PATHS.getPathWithinApplication(request),
                responder);
    }

    private RateLimitFilter(RequestMatcher limited, RateLimitProperties properties, int capacity,
            Function<HttpServletRequest, String> keyOf, ProblemErrorResponder responder) {
        this.limited = limited;
        this.properties = properties;
        this.capacity = capacity;
        this.keyOf = keyOf;
        this.responder = responder;
        this.buckets = Caffeine.newBuilder()
                .maximumSize(MAXIMUM_TRACKED_CLIENTS)
                .expireAfterAccess(properties.window().multipliedBy(2))
                .build();
    }

    public static RateLimitFilter perCaller(RequestMatcher limited, RateLimitProperties properties,
            ProblemErrorResponder responder) {
        return new RateLimitFilter(limited, properties, properties.ingestionCapacity(),
                RateLimitFilter::callerOf, responder);
    }

    private static String callerOf(HttpServletRequest request) {
        Principal principal = request.getUserPrincipal();
        return principal == null ? request.getRemoteAddr() : principal.getName();
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !properties.enabled() || !limited.matches(request);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
            FilterChain chain) throws ServletException, IOException {
        Bucket bucket = buckets.get(keyOf.apply(request), ignored -> newBucket());
        ConsumptionProbe probe = bucket.tryConsumeAndReturnRemaining(1);
        if (probe.isConsumed()) {
            chain.doFilter(request, response);
            return;
        }
        long retryAfter = Duration.ofNanos(probe.getNanosToWaitForRefill()).toSeconds() + 1;
        response.setHeader(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter));
        responder.respond(request, response, CoreErrorCode.TOO_MANY_REQUESTS,
                "The client exceeded the allowed number of attempts on this endpoint",
                Map.of("retryAfter", retryAfter));
    }

    private Bucket newBucket() {
        return Bucket.builder()
                .addLimit(Bandwidth.builder()
                        .capacity(capacity)
                        .refillGreedy(capacity, properties.window())
                        .build())
                .build();
    }
}
