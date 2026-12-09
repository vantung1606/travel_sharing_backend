# ==========================================
# STAGE 1: Build Java Spring Boot Application
# ==========================================
FROM maven:3.9.9-eclipse-temurin-21-alpine AS builder

WORKDIR /build

COPY pom.xml .
COPY src src
RUN mvn -B -DskipTests clean package

# ==========================================
# STAGE 2: Lightweight Production Runtime
# ==========================================
FROM eclipse-temurin:21-jre-alpine

WORKDIR /app

# Create non-root user for security best practice
RUN addgroup -S wayfare && adduser -S wayfare -G wayfare

# Create runtime directories with permissions
RUN mkdir -p /app/uploads /app/logs && chown -R wayfare:wayfare /app

# Copy built jar from builder
COPY --from=builder --chown=wayfare:wayfare /build/target/*.jar /app/app.jar

# Dynamic port for Railway/Cloud deployments
ENV PORT=8081
EXPOSE 8081

USER wayfare

ENTRYPOINT ["java", "-XX:+UseContainerSupport", "-XX:MaxRAMPercentage=75.0", "-Djava.security.egd=file:/dev/./urandom", "-jar", "/app/app.jar"]
