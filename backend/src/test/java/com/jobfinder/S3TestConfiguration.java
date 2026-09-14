package com.jobfinder;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.testcontainers.containers.GenericContainer;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * LocalStack S3, only for the handful of test classes that need it (import this alongside
 * {@link TestcontainersConfiguration}). Everything else pays nothing for it, since a Testcontainers container
 * only starts when something references it as a Spring bean.
 *
 * <p>{@code DynamicPropertyRegistry} is injected straight into the {@code @Bean} method rather than via a
 * static {@code @DynamicPropertySource} method — the same pattern {@link TestcontainersConfiguration} uses for
 * Kafka. {@code @DynamicPropertySource} is only ever scanned on the test class itself (and its enclosing
 * classes), never on an {@code @Import}-ed configuration class such as this one.
 */
@TestConfiguration(proxyBeanMethods = false)
public class S3TestConfiguration {

    public static final String TEST_BUCKET = "jobfit-test-bucket";
    private static final String REGION = "us-east-1";
    private static final AtomicBoolean BUCKET_READY = new AtomicBoolean(false);

    @Bean(destroyMethod = "")
    GenericContainer<?> localstackContainer(DynamicPropertyRegistry registry) {
        GenericContainer<?> localstack = SharedContainers.LOCALSTACK;
        if (!localstack.isRunning()) {
            localstack.start();
        }
        String endpoint = "http://" + localstack.getHost() + ":" + localstack.getMappedPort(4566);
        registry.add("jobfit.s3.endpoint-override", () -> endpoint);
        registry.add("jobfit.s3.region", () -> REGION);
        registry.add("jobfit.s3.bucket", () -> TEST_BUCKET);
        ensureBucket(localstack);
        return localstack;
    }

    private static void ensureBucket(GenericContainer<?> localstack) {
        if (!BUCKET_READY.compareAndSet(false, true)) {
            return;
        }
        try {
            // No --create-bucket-configuration: us-east-1 is S3's default region and rejects an explicit
            // LocationConstraint for it (real AWS behaviour LocalStack mirrors).
            exec(localstack, "awslocal", "s3api", "create-bucket", "--bucket", TEST_BUCKET);
            exec(localstack, "awslocal", "s3api", "put-bucket-versioning", "--bucket", TEST_BUCKET,
                    "--versioning-configuration", "Status=Enabled");
        } catch (Exception e) {
            throw new IllegalStateException("Could not provision the LocalStack test bucket", e);
        }
    }

    private static void exec(GenericContainer<?> localstack, String... command) throws Exception {
        var result = localstack.execInContainer(command);
        if (result.getExitCode() != 0) {
            throw new IllegalStateException("Command " + String.join(" ", command) + " failed ("
                    + result.getExitCode() + "): " + result.getStderr());
        }
    }
}
