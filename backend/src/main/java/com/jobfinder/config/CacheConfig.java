package com.jobfinder.config;

import com.fasterxml.jackson.databind.JavaType;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jobfinder.company.CompanyController.CompanyResponse;
import com.jobfinder.job.JobDtos.JobSummary;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.cache.RedisCacheManagerBuilderCustomizer;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.cache.RedisCacheConfiguration;
import org.springframework.data.redis.serializer.Jackson2JsonRedisSerializer;
import org.springframework.data.redis.serializer.RedisSerializationContext.SerializationPair;

import java.time.Duration;
import java.util.List;

/**
 * Read caches in Redis. Each cache gets a serializer for its exact type rather than one generic serializer with
 * embedded class names: values stay readable in RedisInsight, and a tampered cache entry can't instantiate
 * arbitrary classes. The manager is transaction-aware, so evictions happen after the DB commit, never before.
 * Redis is never the source of truth: flushing it only makes the next read slower.
 */
@Configuration
@EnableCaching
public class CacheConfig {

    public static final String COMPANIES = "companies";
    public static final String JOBS_OPEN = "jobs-open";

    @Bean
    RedisCacheManagerBuilderCustomizer jobfitCaches(ObjectMapper objectMapper,
                                                    @Value("${jobfit.cache.ttl:10m}") Duration ttl) {
        RedisCacheConfiguration base = RedisCacheConfiguration.defaultCacheConfig()
                .entryTtl(ttl)
                .prefixCacheNameWith("cache:")
                .disableCachingNullValues();
        return builder -> builder
                .transactionAware()
                .disableCreateOnMissingCache()
                .withCacheConfiguration(COMPANIES, base.serializeValuesWith(listOf(objectMapper, CompanyResponse.class)))
                .withCacheConfiguration(JOBS_OPEN, base.serializeValuesWith(listOf(objectMapper, JobSummary.class)));
    }

    private static SerializationPair<Object> listOf(ObjectMapper mapper, Class<?> element) {
        JavaType type = mapper.getTypeFactory().constructCollectionType(List.class, element);
        return SerializationPair.fromSerializer(new Jackson2JsonRedisSerializer<>(mapper, type));
    }
}
