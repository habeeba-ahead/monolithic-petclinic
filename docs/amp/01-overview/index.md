---
title: "PetClinic M&A Integration Platform — Project Overview"
description: "High-level introduction to the PetClinic M&A Integration Platform: purpose, key capabilities, technology stack, and getting-started guide."
section: "01-overview"
order: 1
tags:
  - "aws-cognito"
  - "aws-sns"
  - "eks"
  - "introduction"
  - "java-21"
  - "kubernetes"
  - "m&a"
  - "oidc"
  - "overview"
  - "petclinic"
  - "postgresql"
  - "quick-start"
  - "spring-boot"
  - "thymeleaf"
related:
  - "02-architecture/index.md"
  - "03-domain-models/index.md"
  - "04-api-reference/index.md"
  - "07-security/index.md"
  - "08-operations/index.md"
  - "05-data-layer/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
---

# PetClinic M&A Integration Platform — Project Overview

PetClinic is a **Spring Boot 3 / Java 21** veterinary clinic management platform that has been extended beyond its original Spring PetClinic roots to serve as an **M&A (Mergers & Acquisitions) Data Integration Platform**. The application manages the core clinic domain — owners, pets, visits, and vets — while also providing legal entity attribution, migration orchestration, financial reconciliation, and event-driven integration with downstream systems via AWS SNS. It is deployed on Kubernetes (EKS) and targets a multi-tenant, post-acquisition data consolidation use case.

## System Context

```mermaid
flowchart TD
    subgraph Clients
        Browser["Browser\n(Thymeleaf UI)"]
        APIClient["REST Client\n/api/v1"]
    end

    subgraph PetClinicApp["PetClinic Application (EKS)"]
        App["Spring Boot 3 / Java 21\nport 8080"]
        Mgmt["Actuator\nport 9090"]
    end

    subgraph AWS
        Cognito["AWS Cognito\n(OIDC / Auth)"]
        SNS["AWS SNS\n(3 topics)"]
        RDSPrimary[("RDS PostgreSQL\nPrimary")]
        RDSReplica[("RDS PostgreSQL\nReplica")]
    end

    subgraph Observability
        Prometheus["Prometheus"]
        OTEL["OTEL Collector"]
    end

    Browser -- "HTTPS" --> App
    APIClient -- "HTTPS" --> App
    Browser -- "OAuth2 OIDC" --> Cognito
    Cognito -- "ID Token" --> App
    App -- "JDBC (read-write)" --> RDSPrimary
    App -- "JDBC (read-only)" --> RDSReplica
    App -- "AWS SDK v2" --> SNS
    Mgmt -- "scrape" --> Prometheus
    App -- "OTLP" --> OTEL
```

## Purpose and Scope

The platform serves two distinct but related purposes:

1. **Veterinary Clinic Operations** — Day-to-day management of pet owners, pets, clinical visits, and the veterinarian directory. Staff users register owners, add pets, and record visits with monetary costs. Management users access yearly revenue reports.

2. **M&A Data Integration** — Post-acquisition consolidation of data from acquired clinic systems. Management users trigger migration runs against approved mapping specifications, and the platform reconciles migrated data (row counts, orphan detection, revenue variance) against the source system.

## Key Capabilities

| Capability | Description |
|---|---|
| Owner & Pet Management | Register, search, and update pet owners and their pets via Thymeleaf UI or REST API |
| Visit Recording | Record clinical visits with cost capture and legal entity attribution |
| Vet Directory | Browse veterinarians and their specialties (Caffeine-cached) |
| Revenue Reporting | Yearly revenue aggregation from read-replica (MANAGEMENT role only) |
| Event Publishing | Reliable domain event delivery to AWS SNS via transactional outbox |
| M&A Migration | Orchestrated data migration runs with dry-run support and pre-load snapshot gating |
| Reconciliation | Post-migration row count, orphan, and revenue variance checks |
| Audit Trail | Immutable, tamper-evident audit log for all mutations |

## Technology Stack

| Layer | Technology |
|---|---|
| Language | Java 21 |
| Framework | Spring Boot 3.x |
| UI | Spring MVC + Thymeleaf |
| REST API | Spring MVC `@RestController` + SpringDoc/OpenAPI 3 |
| Security | Spring Security OAuth2/OIDC → AWS Cognito |
| Persistence | Spring Data JPA / Hibernate + PostgreSQL |
| Schema Migrations | Flyway (V1, V2, V3) |
| Connection Pooling | HikariCP (dual pool: primary + replica) |
| Caching | Caffeine (in-process, 10-min TTL) |
| Messaging | AWS SNS SDK v2 via transactional outbox |
| Metrics | Micrometer / Prometheus |
| Tracing | OpenTelemetry (OTLP export) |
| Deployment | Kubernetes (EKS) |

## Application Entry Points

| Entry Point | Port | Description |
|---|---|---|
| HTTP Server | 8080 | Main application (UI + REST API) |
| Actuator Management | 9090 | Health probes, Prometheus metrics, info |
| Outbox Relay Scheduler | — | Polls `outbox_events` every 5 s, publishes to SNS |
| Vet Cache Eviction | — | Evicts `vets` Caffeine cache every 10 min |
| Flyway Migration Runner | — | Runs on startup against primary datasource |

## User Roles

| Role | Cognito Group | Permissions |
|---|---|---|
| `ROLE_STAFF` | `staff` | Owner/pet/visit CRUD, vet directory |
| `ROLE_MANAGEMENT` | `management` | All staff permissions + revenue reports, migration runs, mapping specification approval |

## Quick Start (Local Development)

```bash
# 1. Start a local PostgreSQL instance
docker run -d --name petclinic-db \
  -e POSTGRES_DB=petclinic \
  -e POSTGRES_USER=petclinic \
  -e POSTGRES_PASSWORD=secret \
  -p 5432:5432 postgres:16

# 2. Set required environment variables
export DB_PRIMARY_URL=jdbc:postgresql://localhost:5432/petclinic
export DB_PRIMARY_USERNAME=petclinic
export DB_PRIMARY_PASSWORD=secret
export DB_REPLICA_URL=jdbc:postgresql://localhost:5432/petclinic
export DB_REPLICA_USERNAME=petclinic
export DB_REPLICA_PASSWORD=secret
export COGNITO_CLIENT_ID=<your-cognito-client-id>
export COGNITO_CLIENT_SECRET=<your-cognito-client-secret>
export COGNITO_ISSUER_URI=https://cognito-idp.<region>.amazonaws.com/<pool-id>
export SNS_TOPIC_ARN_VISIT_CREATED=arn:aws:sns:<region>:<account>:visit-created
export SNS_TOPIC_ARN_OWNER_UPDATED=arn:aws:sns:<region>:<account>:owner-updated
export SNS_TOPIC_ARN_PET_UPDATED=arn:aws:sns:<region>:<account>:pet-updated

# 3. Run with the dev profile (includes seed data)
./mvnw spring-boot:run -Dspring-boot.run.profiles=dev

# 4. Open the application
open http://localhost:8080

# 5. View OpenAPI docs
open http://localhost:8080/swagger-ui.html
```

> **Note:** The `dev` profile loads Flyway seed data from `classpath:db/seed`. The `prod` profile loads only `classpath:db/migration`. See [Data Layer](../05-data-layer/index.md) for migration details.

## Related Documentation

- [Architecture Overview](../02-architecture/index.md)
- [Domain Models](../03-domain-models/index.md)
- [API Reference](../04-api-reference/index.md)
- [Security](../07-security/index.md)
- [Operations](../08-operations/index.md)
