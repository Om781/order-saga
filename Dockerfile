# syntax=docker/dockerfile:1
# One image definition for all three services; MODULE picks which one:
#   docker build --build-arg MODULE=order-service -t order-saga/order-service .
# compose.yaml builds each service this way.

FROM eclipse-temurin:25-jdk AS build
ARG MODULE
WORKDIR /src
COPY . .
# The Maven repository is a BuildKit cache, so dependencies download once, not on every build. "locked", because
# compose builds the three images in parallel and they share it.
RUN --mount=type=cache,target=/root/.m2,sharing=locked \
    ./mvnw -B -ntp -q -pl "${MODULE}" -am package -Dmaven.test.skip=true
# Split the jar into layers. Dependencies rarely change, so a code change rebuilds only the small application layer.
RUN java -Djarmode=tools -jar "${MODULE}/target/${MODULE}.jar" extract --layers --launcher --destination /extracted

FROM eclipse-temurin:25-jre
# Never run as root: a compromised app then can't take over the container.
RUN useradd --system --uid 10001 --no-create-home app
WORKDIR /app
COPY --from=build /extracted/dependencies/ ./
COPY --from=build /extracted/spring-boot-loader/ ./
COPY --from=build /extracted/snapshot-dependencies/ ./
COPY --from=build /extracted/application/ ./
USER app
ENTRYPOINT ["java", "org.springframework.boot.loader.launch.JarLauncher"]
