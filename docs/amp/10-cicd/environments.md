---
title: "Environments & Configuration Management"
description: "Environment-specific configuration, Spring profile mapping, and secrets management across dev, staging, and production."
section: "10-cicd"
order: 2
tags:
  - "ascp"
  - "cicd"
  - "configuration"
  - "environments"
  - "flyway"
  - "hikaricp"
  - "irsa"
  - "pool-sizing"
  - "secrets"
  - "secrets-manager"
  - "spring-profiles"
related:
  - "10-cicd/index.md"
  - "05-data-layer/index.md"
  - "07-security/findings.md"
  - "08-operations/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
security_finding_refs:
  - "F-002"
---

# Environments & Configuration Management

The application uses Spring Boot profiles to manage environment-specific configuration. All secrets are injected via environment variables sourced from AWS Secrets Manager at pod startup.

## Environment Matrix

```mermaid
flowchart LR
    subgraph Dev["Development"]
        DevApp["Local JVM\nProfile: dev"]
        DevDB[("Local PostgreSQL\nor Docker")]
    end

    subgraph Staging["Staging (EKS)"]
        StagingApp["EKS Pod\nProfile: default"]
        StagingDB[("RDS PostgreSQL\n(staging instance)")]
    end

    subgraph Prod["Production (EKS)"]
        ProdApp["EKS Pod\nProfile: prod"]
        ProdDB[("RDS PostgreSQL\n(prod instance)")]
        ProdReplica[("RDS Read Replica")]
    end

    DevApp --> DevDB
    StagingApp --> StagingDB
    ProdApp --> ProdDB
    ProdApp --> ProdReplica
```

## Spring Profile Mapping

| Environment | Active Profile | Flyway Locations | Seed Data | Log Format |
|---|---|---|---|---|
| Local dev | `dev` | `db/migration` + `db/seed` | Yes | Human-readable |
| Staging | `default` | `db/migration` only | No | JSON |
| Production | `prod` | `db/migration` only | No | JSON |

The `prod` profile overrides datasource URLs, pool sizes, and logging format. It does **not** include `db/seed` in Flyway locations.

## Secrets Injection

Secrets are stored in AWS Secrets Manager and injected into pods via the AWS Secrets and Configuration Provider (ASCP) for Kubernetes, or via environment variables set in the EKS pod spec from Secrets Manager references.

```yaml
# Example pod env var from Secrets Manager
env:
  - name: DB_PRIMARY_PASSWORD
    valueFrom:
      secretKeyRef:
        name: petclinic-db-credentials
        key: password
```

AWS credentials for the application are provided via IRSA (IAM Roles for Service Accounts) — no static AWS access keys are used anywhere.

## Configuration Hierarchy

Spring Boot resolves configuration in the following order (highest priority first):

1. Environment variables (injected by Kubernetes)
2. `application-{profile}.yml` (profile-specific overrides)
3. `application.yml` (base configuration with `${VAR}` placeholders)

All sensitive values in `application.yml` use `${ENV_VAR_NAME}` placeholders with no default values, ensuring the application fails fast at startup if a required secret is missing.

## HikariCP Pool Sizing

The primary connection pool size is computed dynamically from `APP_REPLICA_COUNT`:

```
pool_size = max(2, floor(DB_MAX_CONNECTIONS / APP_REPLICA_COUNT))
```

This prevents connection exhaustion when multiple replicas are running. Set `APP_REPLICA_COUNT` to match the Kubernetes `replicas` value in the deployment manifest.

## Flyway Migration Safety Rules

1. **Never drop columns or tables** in a migration that is deployed alongside a running application version that still reads those columns.
2. **Always make migrations backward-compatible** — the old application version must be able to run against the new schema during a rolling update.
3. **Never modify an existing migration** — Flyway will detect the checksum change and refuse to start.
4. **Seed data belongs in `db/seed`**, not `db/migration`. The production Flyway configuration must never include `classpath:db/seed`. (See F-002 for the current violation.)
