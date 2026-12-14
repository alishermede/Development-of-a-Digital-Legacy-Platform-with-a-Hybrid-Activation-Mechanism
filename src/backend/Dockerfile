# syntax=docker/dockerfile:1
# Build context: the repository root, because the build needs the API contract (ADR 0002) and .git (the commit
# shown by /health). The context is limited by Dockerfile.dockerignore. Run through Docker Compose:
#   docker compose up --build

FROM eclipse-temurin:21-jdk AS build
WORKDIR /workspace
# The pattern makes .git optional: a source archive has none, and then /health shows the project version.
COPY .gi[t] .git
COPY prototype/api/openapi.yaml prototype/api/openapi.yaml
COPY src/backend/.mvn src/backend/.mvn
COPY src/backend/mvnw src/backend/pom.xml src/backend/
COPY src/backend/src src/backend/src
WORKDIR /workspace/src/backend
# A Windows checkout may have CRLF in mvnw. Tests need Docker (Testcontainers), so they run in CI and with
# ./mvnw verify, not here.
RUN --mount=type=cache,target=/root/.m2 \
    sed -i 's/\r$//' mvnw \
    && sh mvnw -B -ntp -DskipTests package \
    && cp target/backend-*.jar /workspace/app.jar

FROM eclipse-temurin:21-jre
RUN groupadd --system app && useradd --system --gid app --no-create-home app
COPY --from=build /workspace/app.jar /app/app.jar
USER app
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
