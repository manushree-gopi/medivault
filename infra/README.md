# MediVault Production Infrastructure

## Setup

1. Copy `infra/.env.example` to `infra/.env` and set real values for `DB_NAME`, `DB_USER`, `DB_PASSWORD`, and `DOMAIN`.
   - Use your production domain (with ports `80` and `443` reachable) for automatic HTTPS, or `localhost` for local testing.
2. Build and start the production stack from the repository root (Compose v2 automatically reads `infra/.env`):

```bash
docker compose -f infra/docker-compose.prod.yml up -d --build
```

## Common Commands

```bash
# Check service status and healthchecks
docker compose -f infra/docker-compose.prod.yml ps

# Tail logs
docker compose -f infra/docker-compose.prod.yml logs -f

# Stop services while keeping database and TLS certificate volumes
docker compose -f infra/docker-compose.prod.yml down
```

## Notes

- Only `caddy` publishes ports (`80` and `443`); `backend`, `postgres`, and `redis` stay internal to the Compose network.
- Caddy persists TLS certificates and configuration in the `caddy_data` and `caddy_config` named volumes.
