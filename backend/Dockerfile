# ==============================================================================
# Multi-Stage Dockerfile for TimeFlow Backend (Spring Boot 3.4.5, Java 21)
# Optimized for Render Free Web Service and Neon PostgreSQL
# ==============================================================================

# ------------------------------------------------------------------------------
# Stage 1: Build stage
# ------------------------------------------------------------------------------
FROM maven:3.9.9-eclipse-temurin-21-jammy AS builder

WORKDIR /build

# Copy Maven POM file and pre-fetch dependencies for Docker layer caching
COPY pom.xml .
RUN mvn dependency:go-offline -B || true

# Copy application source code
COPY src ./src

# Build production executable fat JAR skipping test execution
# (Unit tests rely on local development test slices; deployment builds package the app)
RUN mvn clean package -DskipTests -B

# Extract the Spring Boot fat JAR into an un-nested layout (app.jar + lib/)
# to eliminate nested JAR classloading overhead at startup
RUN java -Djarmode=tools -jar target/timeflow-api-1.0.0.jar extract --destination /build/extracted --application-filename app.jar

# ------------------------------------------------------------------------------
# Stage 2: Runtime stage
# ------------------------------------------------------------------------------
FROM eclipse-temurin:21-jre-jammy

# Create non-root system group and user for secure container execution
RUN groupadd -r timeflow && useradd -r -g timeflow -u 10001 timeflow

WORKDIR /app

# Copy the extracted application JAR and un-nested dependency libraries from builder stage
COPY --from=builder /build/extracted/ ./

# Set file ownership to non-root user
RUN chown -R timeflow:timeflow /app

# Switch to non-root execution
USER timeflow:timeflow

# Default port expected by Render (Render dynamically sets PORT at runtime, e.g. 10000)
ENV PORT=8080
EXPOSE 8080

# Execute Spring Boot with container support and memory constraints
# - MaxRAMPercentage=75.0 prevents JVM from exceeding container memory on Render Free (512MB RAM)
# - exec ensures java runs as PID 1 to receive UNIX termination signals (SIGTERM) gracefully
ENTRYPOINT ["sh", "-c", "exec java $JAVA_OPTS -XX:+UseContainerSupport -XX:MaxRAMPercentage=75.0 -Djava.security.egd=file:/dev/./urandom -jar app.jar"]
