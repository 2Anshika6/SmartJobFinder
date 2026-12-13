package com.jobfinder.portal;

import com.jobfinder.ratelimit.TokenBucketRateLimiter;
import com.jobfinder.ratelimit.TokenBucketRateLimiter.Limit;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import jakarta.annotation.PreDestroy;
import org.apache.hc.client5.http.SystemDefaultDnsResolver;
import org.apache.hc.client5.http.impl.classic.CloseableHttpClient;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.classic.methods.HttpGet;
import org.apache.hc.client5.http.classic.methods.HttpPost;
import org.apache.hc.client5.http.classic.methods.HttpUriRequestBase;
import org.apache.hc.core5.http.ClassicHttpResponse;
import org.apache.hc.core5.http.ContentType;
import org.apache.hc.core5.http.Header;
import org.apache.hc.core5.http.io.entity.StringEntity;
import org.apache.hc.core5.util.Timeout;

import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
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
    private final CloseableHttpClient http;
    private final Map<String, RobotsRules> robotsCache = new ConcurrentHashMap<>();

    public PoliteHttpClient(PortalProperties properties, TokenBucketRateLimiter limiter) {
        this.properties = properties;
        this.limiter = limiter;
        var connections = PoolingHttpClientConnectionManagerBuilder.create()
                .setDnsResolver(new SystemDefaultDnsResolver() {
                    @Override
                    public InetAddress[] resolve(String host) throws UnknownHostException {
                        InetAddress[] addresses = super.resolve(host);
                        checkPublicAddresses(host, addresses);
                        return addresses;
                    }
                })
                .setDefaultConnectionConfig(ConnectionConfig.custom()
                        .setConnectTimeout(Timeout.ofSeconds(5))
                        .setSocketTimeout(Timeout.ofSeconds(REQUEST_TIMEOUT.toSeconds())).build())
                .build();
        this.http = HttpClients.custom().setConnectionManager(connections)
                .setDefaultRequestConfig(RequestConfig.custom()
                        .setResponseTimeout(Timeout.ofSeconds(REQUEST_TIMEOUT.toSeconds()))
                        .setConnectionRequestTimeout(Timeout.ofSeconds(5)).build())
                .disableRedirectHandling().disableAutomaticRetries().disableCookieManagement().build();
    }

    @PreDestroy
    void close() throws IOException {
        http.close();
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
                URI target = current;
                Redirectable result = send(new HttpGet(target), target, kind, response -> {
                    Header location = response.getFirstHeader("Location");
                    int status = response.getCode();
                    if (status >= 300 && status < 400 && location != null) {
                        return new Redirectable(target.resolve(location.getValue().strip()), null);
                    }
                    return new Redirectable(null, readBody(response, target, kind));
                });
                if (result.redirect() == null) {
                    return Optional.of(result.fetched());
                }
                current = result.redirect();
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
            HttpPost request = new HttpPost(uri);
            request.setEntity(new StringEntity(jsonBody, ContentType.APPLICATION_JSON));
            return Optional.of(send(request, uri, kind, response -> readBody(response, uri, kind)));
        } catch (IOException | IllegalArgumentException e) {
            log.debug("POST failed for {}: {}", uri, e.toString());
            return Optional.empty();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Optional.empty();
        }
    }

    private record Redirectable(URI redirect, Fetched fetched) {}

    private Fetched readBody(ClassicHttpResponse response, URI uri, Kind kind) throws IOException {
        int limit = kind == Kind.VENDOR_API ? MAX_API_BYTES : MAX_SITE_BYTES;
        return new Fetched(response.getCode(), uri, readBounded(response, limit));
    }

    private String readBounded(ClassicHttpResponse response, int limit) throws IOException {
        if (response.getEntity() == null) return "";
        try (InputStream body = response.getEntity().getContent()) {
            byte[] bytes = body.readNBytes(limit + 1);
            if (bytes.length > limit) throw new IOException("Response exceeded size limit");
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private <T> T send(HttpUriRequestBase request, URI uri, Kind kind,
                       org.apache.hc.core5.http.io.HttpClientResponseHandler<T> handler)
            throws IOException, InterruptedException {
        throttle(uri.getHost(), kind == Kind.VENDOR_API
                ? properties.apiRequestsPerSecond() : properties.siteRequestsPerSecond());
        request.setHeader("User-Agent", properties.userAgent());
        request.setHeader("Accept", kind == Kind.VENDOR_API ? "application/json" : "text/html,application/xhtml+xml");
        return http.execute(request, handler);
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
            return send(new HttpGet(robotsUri), robotsUri, Kind.COMPANY_SITE, response ->
                    response.getCode() == 200 ? RobotsRules.parse(readBounded(response, 512 * 1024), "JobFit")
                            : RobotsRules.ALLOW_ALL);
        } catch (IOException e) {
            log.debug("No robots.txt at {}: {}", origin, e.toString());
        }
        return RobotsRules.ALLOW_ALL;
    }

    private boolean isSafeTarget(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!(scheme.equals("https") || scheme.equals("http")) || uri.getHost() == null
                || uri.getRawUserInfo() != null) return false;
        try {
            // Validate literal addresses as well as hostnames. The connection resolver repeats validation
            // against the exact addresses returned to the socket connector.
            checkPublicAddresses(uri.getHost(), InetAddress.getAllByName(uri.getHost()));
            return true;
        } catch (UnknownHostException e) {
            return false;
        }
    }

    private void checkPublicAddresses(String host, InetAddress[] addresses) throws UnknownHostException {
        if (properties.allowPrivateAddresses()) return;
        for (InetAddress address : addresses) {
            byte[] bytes = address.getAddress();
            boolean sharedIpv4 = bytes.length == 4 && (bytes[0] & 255) == 100 && (bytes[1] & 192) == 64;
            if (address.isLoopbackAddress() || address.isSiteLocalAddress() || address.isLinkLocalAddress()
                    || address.isAnyLocalAddress() || address.isMulticastAddress()
                    || sharedIpv4 || isIpv6UniqueLocal(address)) {
                throw new UnknownHostException("Non-public address for " + host);
            }
        }
    }

    /** fc00::/7, the IPv6 counterpart of 10/8 and 192.168/16, which isSiteLocalAddress does not cover. */
    private static boolean isIpv6UniqueLocal(InetAddress address) {
        return address instanceof java.net.Inet6Address && (address.getAddress()[0] & 0xfe) == 0xfc;
    }
}
