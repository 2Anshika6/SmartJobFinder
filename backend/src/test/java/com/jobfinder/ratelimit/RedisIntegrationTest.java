package com.jobfinder.ratelimit;

import com.jobfinder.TestcontainersConfiguration;
import com.jobfinder.auth.JwtService;
import com.jobfinder.config.CacheConfig;
import com.jobfinder.ratelimit.TokenBucketRateLimiter.Limit;
import org.junit.jupiter.api.Test;
import com.jobfinder.profile.ProfileTestSupport;
import com.jobfinder.profile.UserProfileRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;

import java.util.UUID;

import static com.jobfinder.auth.AuthTestSupport.authAs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class RedisIntegrationTest {

    @Autowired TokenBucketRateLimiter limiter;
    @Autowired StringRedisTemplate redis;
    @Autowired MockMvc mvc;
    @Autowired JwtService jwt;

    @Autowired UserProfileRepository operatorProfiles;
    private Long operatorId;

    @org.junit.jupiter.api.BeforeEach
    void createCatalogOperator() {
        operatorId = ProfileTestSupport.operatorId(operatorProfiles);
    }

    @Test
    void bucketAllowsBurstThenMakesCallersWait() {
        String key = TokenBucketRateLimiter.domainKey("test-" + UUID.randomUUID() + ".example");
        Limit twoPerBurstOnePerSecond = new Limit(2, 1.0);

        assertThat(limiter.tryAcquire(key, twoPerBurstOnePerSecond).acquired()).isTrue();
        assertThat(limiter.tryAcquire(key, twoPerBurstOnePerSecond).acquired()).isTrue();

        TokenBucketRateLimiter.Result third = limiter.tryAcquire(key, twoPerBurstOnePerSecond);
        assertThat(third.acquired()).isFalse();
        assertThat(third.retryAfter().toMillis()).isBetween(1L, 1000L);
        assertThat(redis.getExpire(key)).isPositive(); // idle buckets clean themselves up
    }

    @Test
    void bucketRefillsOverTime() throws InterruptedException {
        String key = TokenBucketRateLimiter.domainKey("refill-" + UUID.randomUUID() + ".example");
        Limit onePerFiftyMs = new Limit(1, 20.0);

        assertThat(limiter.tryAcquire(key, onePerFiftyMs).acquired()).isTrue();
        assertThat(limiter.tryAcquire(key, onePerFiftyMs).acquired()).isFalse();
        Thread.sleep(120);
        assertThat(limiter.tryAcquire(key, onePerFiftyMs).acquired()).isTrue();
    }

    @Test
    void companyListIsCachedInRedisAndEvictedAfterAWrite() throws Exception {
        String cacheKey = "cache:" + CacheConfig.COMPANIES + "::SimpleKey []";
        mvc.perform(get("/api/companies").with(authAs(jwt, operatorId))).andExpect(status().isOk());
        assertThat(redis.hasKey(cacheKey)).isTrue();

        String name = "Cache Test Co " + UUID.randomUUID();
        mvc.perform(post("/api/companies").with(authAs(jwt, operatorId)).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\": \"" + name + "\"}"))
                .andExpect(status().isCreated());
        assertThat(redis.hasKey(cacheKey)).isFalse();

        // The next read sees the new company, i.e. the cache was not serving stale data.
        mvc.perform(get("/api/companies").with(authAs(jwt, operatorId)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[?(@.name == '" + name + "')]").exists());
    }
}
