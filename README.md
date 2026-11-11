# StockSync

Inventory and order hub for multi-channel sellers. It keeps one source of truth for stock, reserves units atomically when orders arrive from any channel, and never oversells, even under concurrent load.

## Stack

- **Backend:** Java 25, Spring Boot, Postgres, Flyway
- **Frontend:** React, TypeScript, Vite
- **Infra:** Docker, GitHub Actions, AWS

## Status

Work in progress.

## Running locally

```bash
docker compose up -d db
cd backend && ./mvnw spring-boot:run
cd frontend && npm install && npm run dev
```

## Configuration

- `JWT_SECRET` (environment variable): signing secret for HS256 JWTs. Required in production; defaults to `dev-only-secret-change-me-at-least-32-bytes` for local development.