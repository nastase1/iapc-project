# Build from the repository root:  docker build -f gateway-ingestion-service/Dockerfile -t edupulse/gateway-ingestion-service:1.0.0 .
FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY gateway-ingestion-service/pom.xml gateway-ingestion-service/pom.xml
COPY gateway-ingestion-service/src gateway-ingestion-service/src
RUN mvn -B -ntp -f gateway-ingestion-service/pom.xml -DskipTests package

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /workspace/gateway-ingestion-service/target/*.jar /app/app.jar

# Configuration comes from the environment at run time (no secrets in the image):
#   SPRING_DATASOURCE_URL, SPRING_DATASOURCE_USERNAME, SPRING_DATASOURCE_PASSWORD,
#   JWT_SECRET, OPENAI_API_KEY, INGESTION_ALLOWED_DOMAINS (optional)
USER 10001:10001
EXPOSE 8080
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
