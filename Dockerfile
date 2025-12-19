FROM maven:3.9-eclipse-temurin-17 AS build

WORKDIR /app

COPY pom.xml .
RUN mvn -q -B dependency:resolve

COPY src ./src
RUN mvn -q -B package -DskipTests

FROM eclipse-temurin:17-jre

WORKDIR /app

# Versiyon değişse bile çalışsın diye wildcard ile jar'ı kopyalayıp app.jar olarak adlandırıyoruz
COPY --from=build /app/target/freqchat-*.jar app.jar

ENV SPRING_PROFILES_ACTIVE=prod
# Redis host/port; Docker compose veya platform tarafında override edilebilir
ENV SPRING_REDIS_HOST=redis
ENV SPRING_REDIS_PORT=6379

EXPOSE 8080

ENTRYPOINT ["java","-jar","app.jar"]



