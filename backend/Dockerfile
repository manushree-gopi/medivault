# Stage 1: Build the executable JAR with the Maven Wrapper
FROM eclipse-temurin:21-jdk-noble AS build
WORKDIR /app

COPY .mvn/ .mvn/
COPY mvnw pom.xml ./
RUN chmod +x mvnw && ./mvnw dependency:resolve dependency:resolve-plugins -B

COPY src/ src/
RUN ./mvnw package -DskipTests -B

# Stage 2: Run the application on a slim JRE 21 image as a non-root user
FROM eclipse-temurin:21-jre-alpine
WORKDIR /app

RUN addgroup -S app && adduser -S -G app app
COPY --from=build --chown=app:app /app/target/*.jar app.jar

USER app
EXPOSE 8080

ENTRYPOINT ["java", "-jar", "/app/app.jar"]
