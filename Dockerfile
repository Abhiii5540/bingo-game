FROM node:24-bookworm-slim AS frontend
WORKDIR /build/frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ ./
RUN npm run build

FROM maven:3.9-eclipse-temurin-21 AS backend
WORKDIR /build/backend
COPY backend/pom.xml ./
COPY backend/src/ ./src/
COPY --from=frontend /build/frontend/dist/ /build/frontend/dist/
RUN mvn -B package

FROM eclipse-temurin:21-jre
WORKDIR /app
COPY --from=backend /build/backend/target/bingo-game-*.jar ./bingo-game.jar
EXPOSE 10000
USER 10001
ENTRYPOINT ["sh", "-c", "exec java -jar /app/bingo-game.jar --server.port=\"${PORT:-10000}\""]
