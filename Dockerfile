# One image, two PatchDay services: rt-api (RT_ROLE=api) and rt-poller (RT_ROLE=poller).
#   docker build --build-arg APP_VERSION=3f9c2ab -t patchday/rt-api:3f9c2ab .
# BAD_RELEASE bakes a staged failure into the image (like PatchDay's Python services), so a canary
# is genuinely different code from stable:  --build-arg BAD_RELEASE=500-on-status

FROM eclipse-temurin:25-jdk AS build
WORKDIR /src
COPY gradlew settings.gradle.kts build.gradle.kts ./
COPY gradle gradle
RUN ./gradlew --no-daemon --quiet dependencies > /dev/null
COPY src src
RUN ./gradlew --no-daemon --quiet bootJar -x test

FROM eclipse-temurin:25-jre
ARG APP_VERSION=dev
ARG BAD_RELEASE=""
ENV APP_VERSION=${APP_VERSION} \
    BAD_RELEASE=${BAD_RELEASE} \
    JAVA_TOOL_OPTIONS="-XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError"
LABEL org.opencontainers.image.version=${APP_VERSION} \
      org.opencontainers.image.source="https://github.com/KevinPalaquibay/ranked-tracker" \
      dev.patchday.bad-release=${BAD_RELEASE}
WORKDIR /app
COPY --from=build /src/build/libs/ranked-tracker.jar app.jar
RUN useradd --uid 10001 --no-create-home app
USER 10001
EXPOSE 8000
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
