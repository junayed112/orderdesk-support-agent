# syntax=docker/dockerfile:1
# Build stage: compile with the Maven wrapper on JDK 21. The Maven repository is a BuildKit cache
# mount (U8 Q11), so a rebuild downloads nothing new.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN --mount=type=cache,target=/root/.m2 sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src src
RUN --mount=type=cache,target=/root/.m2 ./mvnw -B -q -DskipTests package

# Run stage: JRE only, non-root user.
FROM eclipse-temurin:21-jre
RUN groupadd --system --gid 10001 orderdesk && useradd --system --uid 10001 --gid 10001 orderdesk \
 && mkdir -p /app/data /app/reports && chown orderdesk:orderdesk /app/reports
WORKDIR /app
# U8 Q4: the client's export and policies, unchanged, so the server needs no checkout. Local compose
# mounts ./data over this folder.
COPY data/orders.csv /app/data/orders.csv
COPY data/policies /app/data/policies
COPY --from=build /src/target/orderdesk-*.jar /app/orderdesk.jar
USER orderdesk
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/orderdesk.jar"]
