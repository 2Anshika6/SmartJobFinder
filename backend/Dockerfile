# Phase 13. Build context is backend/ (see infra/docker-compose.prod.yml). Two stages so the runtime image
# never carries Maven or the build cache — only a JRE and the jar.

FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /build
# Dependencies first so `docker build` caches them across source-only changes.
COPY pom.xml .
RUN mvn -q -B dependency:go-offline
COPY src ./src
# Not -o: dependency:go-offline resolves compile/runtime deps but misses some test-scope and plugin-transitive
# ones (surefire's own deps still get resolved even with -DskipTests). The build has network here regardless.
RUN mvn -q -B -DskipTests package

FROM eclipse-temurin:21-jre-alpine
RUN addgroup -S jobfit && adduser -S jobfit -G jobfit
WORKDIR /app
COPY --from=build /build/target/jobfinder-*.jar app.jar
USER jobfit
EXPOSE 8080
# MaxRAMPercentage, not -Xmx: lets the JVM size the heap from the container's cgroup memory limit
# (docker-compose.prod.yml's mem_limit), matching docs/PLAN.md's ~1.2 GB budget for this service.
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=70.0", "-jar", "app.jar"]
