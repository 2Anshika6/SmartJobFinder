package com.jobfinder;

import org.testcontainers.containers.FixedHostPortGenericContainer;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.utility.DockerImageName;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.ServerSocket;
import java.time.Duration;

/**
 * One Postgres, Kafka and Redis per test JVM, same images as infra/docker-compose.yml. They are shared by every
 * Spring test context on purpose: each context runs Kafka consumers in the same consumer group, so any context may
 * consume any event, and that only works if they all write to the same database. Tests therefore use unique data
 * and never assert on global row counts. Ryuk removes the containers when the JVM exits.
 */
public final class SharedContainers {

    // Default max_connections (100) gets tight once a dozen-plus @SpringBootTest classes each open their own
    // Hikari pool against this one shared container over the course of a full suite run.
    public static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"))
                    .withCommand("postgres", "-c", "max_connections=300");

    @SuppressWarnings("resource")
    public static final GenericContainer<?> REDIS =
            new GenericContainer<>(DockerImageName.parse("redis:7.4-alpine")).withExposedPorts(6379);

    private static final int KAFKA_HOST_PORT = freePort();

    /**
     * Plain single-node KRaft broker, configured like the compose one. Testcontainers' KafkaContainer is not used:
     * it starts by copying a script into the container, and that copy never lands on Docker Desktop 29 here, so
     * the container waits forever. A broker must advertise the address clients reach it on, which is only known
     * before start if the host port is fixed, hence a free port picked up front.
     */
    @SuppressWarnings({"resource", "deprecation"})
    public static final GenericContainer<?> KAFKA =
            new FixedHostPortGenericContainer<>("apache/kafka:3.9.1")
                    .withFixedExposedPort(KAFKA_HOST_PORT, 9092)
                    .withEnv("KAFKA_NODE_ID", "1")
                    .withEnv("KAFKA_PROCESS_ROLES", "broker,controller")
                    .withEnv("KAFKA_CONTROLLER_QUORUM_VOTERS", "1@localhost:9093")
                    .withEnv("KAFKA_LISTENERS", "PLAINTEXT://:9092,CONTROLLER://:9093")
                    .withEnv("KAFKA_ADVERTISED_LISTENERS", "PLAINTEXT://localhost:" + KAFKA_HOST_PORT)
                    .withEnv("KAFKA_LISTENER_SECURITY_PROTOCOL_MAP", "PLAINTEXT:PLAINTEXT,CONTROLLER:PLAINTEXT")
                    .withEnv("KAFKA_CONTROLLER_LISTENER_NAMES", "CONTROLLER")
                    .withEnv("KAFKA_INTER_BROKER_LISTENER_NAME", "PLAINTEXT")
                    .withEnv("KAFKA_OFFSETS_TOPIC_REPLICATION_FACTOR", "1")
                    .withEnv("KAFKA_TRANSACTION_STATE_LOG_REPLICATION_FACTOR", "1")
                    .withEnv("KAFKA_TRANSACTION_STATE_LOG_MIN_ISR", "1")
                    .withEnv("KAFKA_GROUP_INITIAL_REBALANCE_DELAY_MS", "0")
                    .withEnv("KAFKA_AUTO_CREATE_TOPICS_ENABLE", "false") // as in compose: undeclared topics must fail
                    // Larger than the dev compose file's 256-384m: this one broker ends up carrying every test
                    // class's consumer groups (main + retry-0 + retry-1 + dlq per @RetryableTopic listener) at
                    // once for the whole suite run, far more concurrent groups than production ever has.
                    .withEnv("KAFKA_HEAP_OPTS", "-Xms512m -Xmx768m")
                    .withEnv("CLUSTER_ID", "jobfit-test-kraft-cluster")
                    .waitingFor(Wait.forLogMessage(".*Kafka Server started.*", 1)
                            .withStartupTimeout(Duration.ofMinutes(2)));

    public static String kafkaBootstrapServers() {
        return "localhost:" + KAFKA_HOST_PORT;
    }

    /**
     * A plain container, not the specialized {@code LocalStackContainer}: that subclass copies a startup script
     * into the container the same way {@code KafkaContainer} does above, and that copy never lands here either
     * (the exact same Docker Desktop 29 issue), so the container waits forever. S3 is the only service enabled.
     * Only started for the (few) test classes that import {@link S3TestConfiguration} — declaring the field
     * alone doesn't start a Testcontainers container, so every other test class pays nothing for this.
     */
    @SuppressWarnings("resource")
    public static final GenericContainer<?> LOCALSTACK =
            new GenericContainer<>(DockerImageName.parse("localstack/localstack:4.4"))
                    .withExposedPorts(4566)
                    .withEnv("SERVICES", "s3")
                    .withEnv("AWS_DEFAULT_REGION", "us-east-1")
                    .waitingFor(Wait.forLogMessage(".*Ready\\.\\n", 1).withStartupTimeout(Duration.ofMinutes(2)));

    private static int freePort() {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private SharedContainers() {
    }
}
