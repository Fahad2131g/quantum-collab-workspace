# Quantum-Secure Multi-AI Agent Collaborative Coding Workspace

Monorepo for the FYP platform.

## Structure
- `backend-core/` — Java Spring Boot 3 (Auth, MFA, Passkeys, RBAC, Audit Log, GitHub, Tasks, Billing)
- `collab-service/` — Node.js `y-websocket` CRDT real-time editing server
- `ai-service/` — Python FastAPI (Multi-Agent AI, RAG, ML Security)
- `frontend/` — Next.js prototype & production UI
- `sandbox-runner/` — Isolated Docker sandbox configs (Phase 4)
- `docker-compose.yml` — PostgreSQL (`pgvector`), Redis, MinIO, Mailpit

## Quick Start (Local Development)
1. Copy `.env.example` to `.env`:
   ```powershell
   Copy-Item .env.example .env
   ```
2. Start core infrastructure:
   ```powershell
   docker compose up -d
   ```
3. Run `backend-core`:
   ```powershell
   cd backend-core
   mvn spring-boot:run
   ```
   - Health: `http://localhost:8080/api/v1/health`
   - Swagger UI: `http://localhost:8080/swagger-ui.html`
   - Mailpit (Dev Emails): `http://localhost:8025`
   - MinIO Console: `http://localhost:9001`
