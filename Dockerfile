FROM node:22-alpine AS ui
WORKDIR /app/frontend
COPY frontend/package*.json ./
RUN npm ci
COPY frontend .
COPY benchmarks/results /app/benchmarks/results
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /app
COPY backend/pom.xml .
RUN mvn -B -q dependency:go-offline
COPY backend/src src
COPY --from=ui /app/frontend/dist src/main/resources/static
RUN mvn -q package -DskipTests

FROM eclipse-temurin:21-jre-alpine
COPY --from=backend /app/target/chronos-*.jar /app.jar
USER 10001
ENTRYPOINT ["java","-Xmx384m","-jar","/app.jar"]
