# Build stage: compile with the Maven wrapper on JDK 21.
FROM eclipse-temurin:21-jdk AS build
WORKDIR /src
COPY .mvn .mvn
COPY mvnw pom.xml ./
RUN sed -i 's/\r$//' mvnw && chmod +x mvnw && ./mvnw -B -q dependency:go-offline
COPY src src
RUN ./mvnw -B -q -DskipTests package

# Run stage: JRE only, non-root user.
FROM eclipse-temurin:21-jre
RUN groupadd --system --gid 10001 orderdesk && useradd --system --uid 10001 --gid 10001 orderdesk
WORKDIR /app
COPY --from=build /src/target/orderdesk-*.jar /app/orderdesk.jar
USER orderdesk
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/orderdesk.jar"]
