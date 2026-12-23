FROM node:24-alpine AS ui
WORKDIR /web
COPY ui/package*.json ./
RUN npm ci
COPY ui/ .
RUN npm run build
FROM maven:3.9.11-eclipse-temurin-21 AS build
WORKDIR /build
COPY pom.xml .
COPY src src
COPY --from=ui /web/app.js src/main/resources/static/app.js
RUN mvn -B -ntp package
FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=build /build/target/searchforge-1.0.jar app.jar
USER 10001
ENV SERVER_ADDRESS=0.0.0.0
ENTRYPOINT ["java","-Xmx384m","-jar","app.jar"]
