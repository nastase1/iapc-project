FROM maven:3.9-eclipse-temurin-21 AS build
WORKDIR /workspace
COPY pom.xml ./
COPY rag-query-service/pom.xml rag-query-service/pom.xml
COPY rag-query-service/src rag-query-service/src
RUN mvn -B -ntp -f rag-query-service/pom.xml -DskipTests package

FROM eclipse-temurin:21-jre-jammy
WORKDIR /app
COPY --from=build /workspace/rag-query-service/target/*.jar /app/app.jar
COPY rag-query-service/config/acronyms.txt /app/config/acronyms.txt
RUN chmod 0755 /app/config && chmod 0444 /app/config/acronyms.txt

ENV RAG_ACRONYMS_PATH=/app/config/acronyms.txt \
    EUREKA_CLIENT_ENABLED=false \
    SPRING_AI_MODEL_CHAT=none \
    SPRING_AI_MODEL_EMBEDDING=none \
    SPRING_AUTOCONFIGURE_EXCLUDE=org.springframework.boot.jdbc.autoconfigure.DataSourceAutoConfiguration,org.springframework.ai.vectorstore.pgvector.autoconfigure.PgVectorStoreAutoConfiguration

USER 10001:10001
EXPOSE 8081
ENTRYPOINT ["java", "-jar", "/app/app.jar"]
