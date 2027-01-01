FROM alpine:3.21 AS download
ARG OTEL_AGENT_VERSION="2.34.0"
RUN apk add --no-cache curl \
    && curl --silent --fail -L \
    "https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v${OTEL_AGENT_VERSION}/opentelemetry-javaagent.jar" \
    -o "/tmp/opentelemetry-javaagent.jar" \
    && echo "da44154cea128257779c8a782b9651fd7c0c6aa177cd3810f9a867ac8509555d  /tmp/opentelemetry-javaagent.jar" | sha256sum -c -

FROM --platform=$BUILDPLATFORM gradle:8.14-jdk17 AS build
WORKDIR /home/gradle/src
ENV GRADLE_USER_HOME=/home/gradle/cache
COPY --chown=gradle:gradle gradle/ gradle/
COPY --chown=gradle:gradle gradlew settings.gradle build.gradle ./
COPY --chown=gradle:gradle common/build.gradle common/
COPY --chown=gradle:gradle portfogram-api/build.gradle portfogram-api/
COPY --chown=gradle:gradle portfogram-auth/build.gradle portfogram-auth/
COPY --chown=gradle:gradle portfogram-batch/build.gradle portfogram-batch/
RUN chmod +x ./gradlew \
    && ./gradlew dependencies --no-daemon :common:resolveBuildDependencies :portfogram-auth:resolveBuildDependencies

COPY --chown=gradle:gradle common/src/ common/src/
COPY --chown=gradle:gradle portfogram-auth/src/ portfogram-auth/src/
RUN ./gradlew :portfogram-auth:bootJar --no-daemon \
    && cp portfogram-auth/build/libs/*.jar app.jar \
    && java -Djarmode=tools -jar app.jar extract --layers --launcher --destination layers

FROM eclipse-temurin:17-jre-jammy AS runtime
WORKDIR /app
RUN groupadd --system --gid 1000 app \
    && useradd --system --uid 1000 --gid app app
COPY --from=download --chown=1000:1000 /tmp/opentelemetry-javaagent.jar /app/opentelemetry-javaagent.jar
COPY --from=build --chown=1000:1000 /home/gradle/src/layers/dependencies/ ./
COPY --from=build --chown=1000:1000 /home/gradle/src/layers/spring-boot-loader/ ./
COPY --from=build --chown=1000:1000 /home/gradle/src/layers/snapshot-dependencies/ ./
COPY --from=build --chown=1000:1000 /home/gradle/src/layers/application/ ./
USER 1000:1000
EXPOSE 8080 8081
ENTRYPOINT ["java", \
    "-XX:MaxRAMPercentage=60.0", \
    "-XX:+ExitOnOutOfMemoryError", \
    "-Djava.io.tmpdir=/tmp", \
    "-javaagent:/app/opentelemetry-javaagent.jar", \
    "org.springframework.boot.loader.launch.JarLauncher"]
