# Stage 1: Build with Maven and Java 21
FROM maven:3.9.9-eclipse-temurin-21-alpine AS build
WORKDIR /app

COPY pom.xml .
RUN mvn dependency:go-offline -B

COPY src ./src
RUN mvn clean package -DskipTests -B

# Stage 2: Minimal Java 21 JRE Alpine runtime with non-root user
FROM eclipse-temurin:21-jre-alpine AS runtime
WORKDIR /app

RUN addgroup -S sentinelai && adduser -S sentinelai -G sentinelai

COPY --from=build /app/target/*.jar app.jar
RUN chown sentinelai:sentinelai app.jar

USER sentinelai

EXPOSE 8080

ENTRYPOINT ["java", "-jar", "app.jar"]
