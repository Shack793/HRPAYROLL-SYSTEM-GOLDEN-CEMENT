# finance-api: build with Maven, run on a JRE. The image holds no secrets; configuration comes from the environment.
FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw
COPY src src
RUN --mount=type=cache,target=/root/.m2 \
    ./mvnw -q -B package -DskipTests && cp target/finance-api-*.jar /src/app.jar

FROM eclipse-temurin:25-jre
# Ubuntu publishes security fixes days or weeks before the base image is rebuilt with them (glibc's
# CVE-2026-136270 was one), so the image takes them when it is built.
# The base image also ships Canonical's pebble service manager, built with an old Go; the API runs java
# directly and never starts it, so it is removed rather than left for the scanner to flag.
RUN apt-get update && DEBIAN_FRONTEND=noninteractive apt-get upgrade -y && rm -rf /var/lib/apt/lists/* \
    && rm -f /usr/bin/pebble \
    && useradd --system --uid 10001 finance && mkdir -p /var/lib/finance/documents && chown finance /var/lib/finance/documents
USER finance
WORKDIR /app
COPY --from=build /src/app.jar app.jar
ENV JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -Duser.timezone=UTC"
EXPOSE 8080
HEALTHCHECK --interval=15s --timeout=3s --retries=10 CMD bash -c '</dev/tcp/127.0.0.1/8080'
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
