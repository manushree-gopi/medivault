# MediVault
[![CI](https://github.com/manushree-gopi/medivault/actions/workflows/ci.yml/badge.svg)](https://github.com/manushree-gopi/medivault/actions/workflows/ci.yml)

MediVault is a consent-based lifelong health-records platform for Indian families (prototype, dummy data only).

## Live Demo

- Endpoint: https://medivault-api-pdnr.onrender.com/api/hello
- Note: Runs on a free instance, so the first request after inactivity can take about a minute to wake up.

## Current Status

- **Phase 0 (Done):**
  - Spring Boot backend with health and greeting endpoints (`/actuator/health`, `/api/hello`)
  - Spring Security default-deny configuration
  - Docker setup for the backend
  - Docker Compose configuration for Postgres, Redis, and LocalStack
  - Caddy HTTPS configuration and production Compose setup
  - GitHub Actions CI
  - Deployed on Render
- **Everything else:** Planned.

## Tech Stack

- **Current:** Java 21, Spring Boot 3, Spring Security, Maven, Docker, Docker Compose, GitHub Actions, Render
- **Planned:** PostgreSQL + pgvector, Redis, React, Gemini

## Run Locally

1. Copy `infra/.env.example` to `infra/.env` and set local values for `DB_NAME`, `DB_USER`, and `DB_PASSWORD`.
2. Start the dev services from the repository root:

```powershell
docker compose -f infra/docker-compose.dev.yml up -d
```

3. Run the backend from the `backend` directory:

```powershell
cd backend
.\mvnw.cmd spring-boot:run
```

## Limitations

- Dummy data only
- No real hospital integration
- Not a medical advice tool
- Identity verification will be simulated
