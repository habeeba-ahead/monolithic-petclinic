---
title: "Integrations Overview"
description: "Overview of all external service integrations: AWS SNS event publishing, AWS Cognito OIDC, and PostgreSQL read replica."
section: "06-integrations"
order: 1
tags:
  - "aws"
  - "cognito"
  - "flowchart"
  - "integrations"
  - "irsa"
  - "outbox"
  - "postgresql"
  - "secrets-management"
  - "sns"
related:
  - "06-integrations/sns-outbox.md"
  - "06-integrations/cognito-oidc.md"
  - "07-security/index.md"
  - "05-data-layer/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
adr_references:
  - "DEC-009"
---

# Integrations Overview

PetClinic integrates with three external systems:

| System | Purpose | Protocol |
|---|---|---|
| AWS Cognito | OIDC authentication and group-to-role mapping | OAuth2 Authorization Code / OIDC |
| AWS SNS | Reliable domain event publishing via transactional outbox | AWS SDK v2 (HTTPS) |
| PostgreSQL (Primary + Replica) | Transactional persistence and read-only reporting | JDBC / HikariCP |

## Integration Map

```mermaid
flowchart LR
    subgraph App["Spring Boot Application"]
        SecCfg["SecurityConfig\n(OIDC)"]
        OutboxRelay["OutboxRelayService\n(scheduler)"]
        SnsAdapter["SnsSnsPublisherAdapter"]
        DSConfig["DataSourceConfig\n(RoutingDataSource)"]
        RevSvc["RevenueService"]
        RecSvc["ReconciliationQueryService"]
    end

    subgraph AWS
        Cognito["AWS Cognito\n(OIDC Provider)"]
        SNS["AWS SNS\n(3 topics)"]
    end

    subgraph DB["PostgreSQL"]
        Primary[("Primary\n(read-write)")]
        Replica[("Replica\n(read-only)")]
    end

    SecCfg -- "OAuth2 OIDC" --> Cognito
    OutboxRelay --> SnsAdapter
    SnsAdapter -- "AWS SDK v2" --> SNS
    DSConfig -- "JDBC" --> Primary
    DSConfig -- "JDBC" --> Replica
    RevSvc --> DSConfig
    RecSvc --> DSConfig
```

## Credential and Secret Management

All integration credentials are injected via environment variables — no secrets are stored in source control (DEC-009):

| Secret | Environment Variable | Consumed By |
|---|---|---|
| DB primary password | `DB_PRIMARY_PASSWORD` | `DataSourceConfig` |
| DB replica password | `DB_REPLICA_PASSWORD` | `DataSourceConfig` |
| Cognito client secret | `COGNITO_CLIENT_SECRET` | `application.yml` |
| SNS topic ARNs | `SNS_TOPIC_VISIT_CREATED`, `SNS_TOPIC_OWNER_UPDATED`, `SNS_TOPIC_PET_UPDATED` | `SnsSnsPublisherAdapter` |

AWS SDK credentials use the default credential chain (IRSA / EKS Pod Identity). No AWS access keys are stored in the application.

## Pages in This Section

- [AWS SNS — Transactional Outbox](./sns-outbox.md) — event publishing, topics, retry, and dead-letter
- [AWS Cognito — OIDC Authentication](./cognito-oidc.md) — OAuth2 flow and group-to-role mapping

See also [Security](../07-security/index.md) for the full authentication and authorization model.