package com.jobfinder.portal;

import com.jobfinder.ratelimit.TokenBucketRateLimiter;
import com.jobfinder.ratelimit.TokenBucketRateLimiter.Limit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The only way the backend fetches third-party URLs. Every request is:
 * <ul>
 *   <li>rate limited per host through the shared Redis token bucket;</li>
 *   <li>checked against robots.txt when it targets a company website;</li>
 *   <li>refused if the host resolves to a loopback, private or link-local address (SSRF), re-checked on every
 *       redirect hop, which is why redirects are followed here rather than by the JDK client;</li>
 *   <li>capped in size and time.</li>
 * </ul>
 * Failures (DNS, timeouts, refusals) return empty: during resolution "not reachable" is an answer, not an error.
 */
@Slf4j
@Component
public class PoliteHttpClient {

    public enum Kind { VENDOR_API, COMPANY_SITE }

    public record Fetched(int status, URI finalUri, String body) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    private static final int MAX_REDIRECTS = 5;
    private static final int MAX_API_BYTES = 10 * 1024 * 1024;
    private static final int MAX_SITE_BYTES = 2 * 1024 * 1024;
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);
    private static final Duration MAX_THROTTLE_WAIT = Duration.ofSeconds(30);

    private final PortalProperties properties;
    private final TokenBucketRateLimiter limiter;
    private final HttpClient http;
    private final Map<String, RobotsRules> robotsCache = new ConcurrentHashMap<>();

    public PoliteHttpClient(PortalProperties properties, TokenBucketRateLimiter limiter) {
        this.properties = properties;
        this.limiter = limiter;
        this.http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }

    public Optional<Fetched> get(URI uri, Kind kind) {
        URI current = uri;
        try {
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                if (!isSafeTarget(current)) {
                    return Optional.empty();
                }
                if (kind == Kind.COMPANY_SITE && !robotsAllow(current)) {
                    log.info("robots.txt disallows {}", current);
                    return Optional.empty();
                }
                HttpResponse<InputStream> response = send(HttpRequest.newBuilder(current).GET(), current, kind);
                int status = response.statusCode();
                Optional<String> location = response.headers().firstValue("location");
                if (status >= 300 && status < 400 && location.isPresent()) {
                    response.body().close();
                    current = current.resolve(location.get().strip());
                    continue;
                }
                return Optional.of(readBody(response, current, kind));
            }
            log.debug("Too many redirects from {}", uri);
            return Optional.empty();
        } catch (IOException | IllegalArgumentException e) {
            log.debug("Fetch failed for {}: {}", current, e.toString());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    /**
     * For vendor APIs that require a POST body (Workday's CXS search). No redirect handling — these endpoints are
     * called directly, never discovered through a redirect chain.
     */
    public Optional<Fetched> post(URI uri, Kind kind, String jsonBody) {
        try {
            if (!isSafeTarget(uri)) {
                return Optional.empty();
            }
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(jsonBody, StandardCharsets.UTF_8));
            HttpResponse<InputStream> response = send(builder, uri, kind);
            return Optional.of(readBody(response, uri, kind));
        } catch (IOException | IllegalArgumentException e) {
            log.debug("POST failed for {}: {}", uri, e.toString());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private Fetched readBody(HttpResponse<InputStream> response, URI uri, Kind kind) throws IOException {
        int limit = kind == Kind.VENDOR_API ? MAX_API_BYTES : MAX_SITE_BYTES;
        try (InputStream body = response.body()) {
            return new Fetched(response.statusCode(), uri, new String(body.readNBytes(limit), StandardCharsets.UTF_8));
        }
    }

    private HttpResponse<InputStream> send(HttpRequest.Builder builder, URI uri, Kind kind)
            throws IOException, InterruptedException {
        throttle(uri.getHost(), kind == Kind.VENDOR_API
                ? properties.apiRequestsPerSecond() : properties.siteRequestsPerSecond());
        HttpRequest request = builder
                .timeout(REQUEST_TIMEOUT)
                .header("User-Agent", properties.userAgent())
                .header("Accept", kind == Kind.VENDOR_API ? "application/json" : "text/html,application/xhtml+xml")
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofInputStream());
    }

    private void throttle(String host, double perSecond) throws IOException, InterruptedException {
        String key = TokenBucketRateLimiter.domainKey(host);
        Limit limit = new Limit(1, perSecond);
        long waited = 0;
        while (true) {
            TokenBucketRateLimiter.Result result = limiter.tryAcquire(key, limit);
            if (result.acquired()) {
                return;
            }
            long sleep = Math.max(10, result.retryAfter().toMillis());
            if (waited + sleep > MAX_THROTTLE_WAIT.toMillis()) {
                throw new IOException("Rate limit wait exceeded for " + host);
            }
            Thread.sleep(sleep);
            waited += sleep;
        }
    }

    private boolean robotsAllow(URI uri) throws InterruptedException {
        String origin = uri.getScheme() + "://" + uri.getAuthority();
        RobotsRules rules = robotsCache.get(origin);
        if (rules == null) {
            rules = fetchRobots(origin);
            robotsCache.put(origin, rules);
        }
        String path = (uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath())
                + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        return rules.allows(path);
    }

    private RobotsRules fetchRobots(String origin) throws InterruptedException {
        try {
            URI robotsUri = URI.create(origin + "/robots.txt");
            HttpResponse<InputStream> response = send(HttpRequest.newBuilder(robotsUri).GET(), robotsUri, Kind.COMPANY_SITE);
            try (InputStream body = response.body()) {
                if (response.statusCode() == 200) {
                    String text = new String(body.readNBytes(512 * 1024), StandardCharsets.UTF_8);
                    return RobotsRules.parse(text, "JobFit");
                }
            }
        } catch (IOException e) {
            log.debug("No robots.txt at {}: {}", origin, e.toString());
        }
        return RobotsRules.ALLOW_ALL;
    }

    /**
     * Resolves the host and refuses internal addresses. The JDK client resolves again when connecting, so a
     * DNS-rebinding attacker could still race this check; acceptable for a single-user tool that only fetches
     * hostnames derived from its own company list.
     */
    private boolean isSafeTarget(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("https") || scheme.equals("http")) || uri.getHost() == null) {
            return false;
        }
        if (properties.allowPrivateAddresses()) {
            return true;
        }
        try {
            for (InetAddress address : InetAddress.getAllByName(uri.getHost())) {
                if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                        || address.isAnyLocalAddress() || address.isMulticastAddress()
                        || isIpv6UniqueLocal(address)) {
                    log.warn("Refusing {}: resolves to non-public address {}", uri.getHost(), address.getHostAddress());
                    return false;
                }
            }
            return true;
        } catch (UnknownHostException e) {
            return false;
        }
    }

    /** fc00::/7, the IPv6 counterpart of 10/8 and 192.168/16, which isSiteLocalAddress does not cover. */
    private static boolean isIpv6UniqueLocal(InetAddress address) {
        return address instanceof java.net.Inet6Address && (address.getAddress()[0] & 0xfe) == 0xfc;
    }
}
