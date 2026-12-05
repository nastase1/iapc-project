# Build from the repository root:  docker build -f audit-analytics-service/Dockerfile -t edupulse/audit-analytics-service:1.0.0 .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY audit-analytics-service/pom.xml audit-analytics-service/pom.xml
COPY audit-analytics-service/src audit-analytics-service/src
RUN mvn -B -ntp -f audit-analytics-service/pom.xml -DskipTests package

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /workspace/audit-analytics-service/target/*.jar /app/app.jar

# Everything environment-specific comes from the environment at run time (no secrets in the image):
#   EUREKA_URL, DB_URL, DB_USERNAME, DB_PASSWORD, JWT_SECRET, JWT_ISSUER,
#   OPENAI_API_KEY, RAG_AUDIT_SERVICE_KEY, RERANK_API_KEY (optional)
USER 10001:10001
EXPOSE 8082
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
