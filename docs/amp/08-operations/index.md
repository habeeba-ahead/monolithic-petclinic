---
title: "Operations Overview"
description: "Deployment topology, environment configuration, health probes, and day-2 operational runbook for the PetClinic M&A platform on EKS."
section: "08-operations"
order: 1
tags:
  - "actuator"
  - "caffeine"
  - "configuration"
  - "deployment"
  - "eks"
  - "environment"
  - "flowchart"
  - "health-probes"
  - "hikaricp"
  - "kubernetes"
  - "operations"
  - "outbox"
  - "scheduled-tasks"
related:
  - "02-architecture/index.md"
  - "08-operations/observability.md"
  - "08-operations/runbook.md"
  - "07-security/index.md"
  - "10-cicd/environments.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
adr_references:
  - "DEC-010"
technical_debt_refs:
  - "TD-012"
security_finding_refs:
  - "F-002"
---

# Operations Overview

The PetClinic M&A platform runs on Amazon EKS. The application is a single Spring Boot 3 / Java 21 process serving HTTP on port 8080, with a separate Spring Actuator management server on port 9090. All configuration is injected via environment variables; no secrets are stored in source control.

See [Architecture Overview](../02-architecture/index.md) for the full system diagram.

## Infrastructure Topology

```mermaid
flowchart TD
    subgraph Internet
        Users["Browser / REST Clients"]
    end

    subgraph AWS
        subgraph VPC
            ALB["Application Load Balancer"]

            subgraph EKS["EKS Cluster"]
                subgraph AppNS["petclinic namespace"]
                    Pod1["App Pod (port 8080)"]
                    Pod2["App Pod (port 8080)"]
                    MgmtPort["Actuator (port 9090)"]
                end
                subgraph MigNS["migration-jobs namespace"]
                    MigJob["Migration Job Pod"]
                end
            end

            subgraph Data
                RDSPrimary[("RDS PostgreSQL\nPrimary")]
                RDSReplica[("RDS PostgreSQL\nReplica")]
            end

            subgraph Messaging
                SNS["AWS SNS\n(3 topics)"]
            end
        end

        subgraph Observability
            CW["CloudWatch Logs"]
            Prometheus["Prometheus / OTEL Collector"]
            ECR["ECR (container images)"]
        end

        Cognito["AWS Cognito\n(OIDC)"]
        SecretsManager["Secrets Manager"]
    end

    Users --> ALB --> Pod1 & Pod2
    Pod1 & Pod2 --> RDSPrimary
    Pod1 & Pod2 --> RDSReplica
    Pod1 & Pod2 --> SNS
    Pod1 & Pod2 --> Cognito
    Pod1 & Pod2 --> SecretsManager
    MgmtPort --> Prometheus
    Pod1 & Pod2 --> CW
    MigJob --> RDSPrimary
    MigJob --> RDSReplica
```

## Ports

| Port | Purpose | Exposure |
|---|---|---|
| 8080 | Application HTTP (Thymeleaf UI + REST API) | ALB → Internet |
| 9090 | Spring Actuator management server | Internal only (Kubernetes NetworkPolicy) |

## Environment Variables

All configuration is injected at runtime. The following variables are required:

| Variable | Description |
|---|---|
| `SERVER_PORT` | Application HTTP port (default `8080`) |
| `MANAGEMENT_PORT` | Actuator port (default `9090`) |
| `DB_PRIMARY_URL` | JDBC URL for the primary PostgreSQL instance |
| `DB_PRIMARY_USERNAME` | Database username |
| `DB_PRIMARY_PASSWORD` | Database password (from Secrets Manager) |
| `DB_REPLICA_URL` | JDBC URL for the read replica |
| `DB_REPLICA_USERNAME` | Replica database username |
| `DB_REPLICA_PASSWORD` | Replica database password |
| `COGNITO_CLIENT_ID` | AWS Cognito OAuth2 client ID |
| `COGNITO_CLIENT_SECRET` | AWS Cognito OAuth2 client secret |
| `COGNITO_ISSUER_URI` | Cognito OIDC issuer URI |
| `SNS_TOPIC_VISIT_CREATED` | ARN for the `visit.created` SNS topic |
| `SNS_TOPIC_OWNER_UPDATED` | ARN for the `owner.updated` SNS topic |
| `SNS_TOPIC_PET_UPDATED` | ARN for the `pet.updated` SNS topic |
| `APP_REPLICA_COUNT` | Number of application replicas (used for HikariCP pool sizing) |
| `OTEL_EXPORTER_OTLP_ENDPOINT` | OpenTelemetry collector endpoint |

## Spring Profiles

| Profile | Flyway Locations | Seed Data | Notes |
|---|---|---|---|
| `default` | `classpath:db/migration` | No | Base configuration |
| `dev` | `classpath:db/migration, classpath:db/seed` | Yes | Local development |
| `test` | `classpath:db/migration, classpath:db/seed` | Yes | Integration tests |
| `prod` | `classpath:db/migration` | No | Production — seed data must never run |

> **⚠️ Deployment Risk (TD-012, F-002):** `V2__seed_dev_data.sql` currently resides in `db/migration`. Until it is moved to `db/seed`, the prod profile must explicitly exclude it or it will insert fictional records into production on first deployment.

## Health Probes

Kubernetes liveness and readiness probes are configured against the Actuator endpoints on port 9090:

```yaml
livenessProbe:
  httpGet:
    path: /actuator/health/liveness
    port: 9090
  initialDelaySeconds: 30
  periodSeconds: 10

readinessProbe:
  httpGet:
    path: /actuator/health/readiness
    port: 9090
  initialDelaySeconds: 20
  periodSeconds: 5
```

The Actuator filter chain (Order 1 in `SecurityConfig`) permits these paths without authentication so probes are never blocked by the OAuth2 login redirect (DEC-010).

## Scheduled Tasks

| Task | Class | Schedule | Purpose |
|---|---|---|---|
| Outbox relay | `OutboxRelayService.relayPending()` | Fixed delay 5 s | Polls `outbox_events` for `PENDING` events and publishes to SNS |
| Vet cache eviction | `VetService.evictVetsCache()` | Fixed delay 10 min | Evicts the `vets` Caffeine cache to force a DB refresh |

Both tasks run in the application process. The outbox relay is the most operationally critical: if it falls behind, SNS consumers will not receive events. Monitor `outbox.events.published`, `outbox.events.failed`, and `outbox.events.dead_letter` Micrometer counters.
