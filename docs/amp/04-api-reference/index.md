---
title: "API Reference Overview"
description: "Overview of the PetClinic dual-surface API: Thymeleaf MVC endpoints and the versioned REST API under /api/v1."
section: "04-api-reference"
order: 1
tags:
  - "api"
  - "cognito"
  - "flowchart"
  - "mvc"
  - "oidc"
  - "openapi"
  - "rest"
  - "springdoc"
  - "surface-area"
  - "swagger"
  - "thymeleaf"
related:
  - "04-api-reference/owners-rest.md"
  - "04-api-reference/vets-rest.md"
  - "04-api-reference/mvc-endpoints.md"
  - "07-security/index.md"
  - "05-data-layer/index.md"
  - "06-integrations/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
---

# API Reference Overview

PetClinic exposes two distinct surface areas:

1. **Thymeleaf MVC UI** — server-rendered HTML pages for browser-based staff and management workflows (port 8080, paths `/owners`, `/pets`, `/vets`, `/management`).
2. **REST API v1** — JSON endpoints under `/api/v1/` for programmatic access by migration tooling and external consumers, documented via SpringDoc/OpenAPI 3.

Both surfaces share the same Spring Security filter chain and require authentication via AWS Cognito OIDC. See [Security](../07-security/index.md) for authentication details.

## Surface Area Map

```mermaid
flowchart LR
    subgraph Clients
        Browser["Browser"]
        APIClient["REST Client"]
        MigTool["Migration Tooling"]
    end

    subgraph App["Spring Boot :8080"]
        subgraph MVC["Thymeleaf MVC"]
            OC["/owners/**"]
            PC["/pets/**"]
            VC["/visits/**"]
            VetC["/vets"]
            MC["/management/**"]
        end
        subgraph REST["REST API /api/v1"]
            OR["/api/v1/owners"]
            VR["/api/v1/vets"]
        end
        subgraph Actuator["Actuator :9090"]
            Health["/actuator/health"]
            Prom["/actuator/prometheus"]
        end
    end

    Browser --> MVC
    APIClient --> REST
    MigTool --> REST
    Browser -.->|"OAuth2 OIDC"| Cognito["AWS Cognito"]
```

## Authentication

All endpoints (except public static assets and liveness/readiness probes) require a valid Cognito-issued OIDC session or Bearer token. The `cognito:groups` claim is mapped to Spring Security roles:

| Cognito Group | Spring Role | Access |
|---|---|---|
| `staff` | `ROLE_STAFF` | Owner/pet/visit management, vet directory |
| `management` | `ROLE_MANAGEMENT` | Revenue reports, migration orchestration |

## Common Response Conventions (REST API)

| Scenario | HTTP Status |
|---|---|
| Successful read | `200 OK` |
| Successful creation | `201 Created` |
| Validation failure | `400 Bad Request` |
| Unauthenticated | `302` redirect to Cognito login |
| Forbidden (wrong role) | `403 Forbidden` |
| Resource not found | `404 Not Found` |
| Server error | `500 Internal Server Error` |

## OpenAPI Documentation

The interactive Swagger UI is available at `/swagger-ui.html` (non-production profiles). The raw OpenAPI 3 spec is served at `/v3/api-docs`.

## Pages in This Section

- [Owners REST API](./owners-rest.md) — `GET/POST/PUT /api/v1/owners`
- [Vets REST API](./vets-rest.md) — `GET /api/v1/vets`
- [MVC Endpoints](./mvc-endpoints.md) — Thymeleaf controller routes

See also [Data Layer](../05-data-layer/index.md) for repository query details and [Integrations](../06-integrations/index.md) for SNS event publishing.