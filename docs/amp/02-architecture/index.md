---
title: "System Architecture Overview"
description: "Layered package architecture, module dependency graph, and key architectural patterns of the PetClinic M&A Integration Platform."
section: "02-architecture"
order: 1
tags:
  - "adr"
  - "architecture"
  - "audit"
  - "caffeine"
  - "ddd"
  - "flowchart"
  - "hikaricp"
  - "java-21"
  - "layers"
  - "modules"
  - "outbox"
  - "read-replica"
  - "sequenceDiagram"
  - "spring-boot"
  - "technical-debt"
related:
  - "02-architecture/module-structure.md"
  - "03-domain-models/index.md"
  - "03-domain-models/ma-entities.md"
  - "05-data-layer/index.md"
  - "06-integrations/sns-outbox.md"
  - "07-security/audit-trail.md"
  - "09-testing/known-bugs.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
  - "sequenceDiagram"
last_validated: "2026-12-01"
adr_references:
  - "DEC-001"
  - "DEC-002"
  - "DEC-003"
  - "DEC-005"
  - "DEC-006"
  - "DEC-012"
---

# System Architecture Overview

The PetClinic M&A Integration Platform follows a **strict four-layer package architecture** (DEC-001): `api` → `service` → `domain` → `infrastructure`. Outer layers depend on inner ones; the domain layer has no framework dependencies beyond JPA annotations. This enforces testability and makes the domain model independent of Spring concerns.

## Layer Diagram

```mermaid
flowchart TD
    subgraph API["API Layer — com.petclinic.api"]
        WebCtrl["Web Controllers\n(Thymeleaf MVC)"]
        RestCtrl["REST Controllers\n(/api/v1)"]
        SecCfg["SecurityConfig\n+ AuditAspect"]
    end

    subgraph SVC["Service Layer — com.petclinic.service"]
        OwnerSvc["OwnerService / PetService"]
        VisitSvc["VisitService"]
        VetSvc["VetService (cached)"]
        RevSvc["RevenueService (replica)"]
        AuditSvc["AuditService (REQUIRES_NEW)"]
        OutboxRelay["OutboxRelayService (scheduler)"]
        MigSvc["MigrationOrchestrationService"]
    end

    subgraph DOM["Domain Layer — com.petclinic.domain"]
        DOwner["Owner / Pet / PetType"]
        DVisit["Visit"]
        DVet["Vet / Specialty"]
        DAudit["AuditEvent"]
        DOutbox["OutboxEvent"]
        DMig["MigrationRun / MappingSpec"]
        DLegal["LegalEntity"]
        DRevenue["YearlyRevenue"]
    end

    subgraph INFRA["Infrastructure Layer — com.petclinic.infrastructure"]
        Repos["JPA Repositories"]
        DSConfig["DataSourceConfig\n(RoutingDataSource)"]
        Messaging["SNS Messaging"]
    end

    API --> SVC
    SVC --> DOM
    SVC --> INFRA
    INFRA --> DOM
```

## Component Map

```mermaid
flowchart TD
    subgraph Clients
        Browser["Browser"]
        APIClient["REST Client"]
    end

    subgraph AppServer["Spring Boot App (port 8080)"]
        WebCtrl["Web Controllers"]
        RestCtrl["REST Controllers"]
        SecCfg["SecurityConfig + AuditAspect"]
        OwnerSvc["OwnerService / PetService"]
        VisitSvc["VisitService"]
        VetSvc["VetService"]
        RevSvc["RevenueService"]
        AuditSvc["AuditService"]
        OutboxRelay["OutboxRelayService"]
        MigSvc["MigrationService"]
        Repos["JPA Repositories"]
        DSConfig["RoutingDataSource"]
        SnsAdapter["SnsSnsPublisherAdapter"]
    end

    subgraph MgmtServer["Actuator (port 9090)"]
        Actuator["/health /prometheus"]
    end

    subgraph External
        Cognito["AWS Cognito"]
        PGPrimary[("PostgreSQL Primary")]
        PGReplica[("PostgreSQL Replica")]
        SNS["AWS SNS"]
        Prometheus["Prometheus"]
    end

    Browser --> WebCtrl
    APIClient --> RestCtrl
    Browser -- "OIDC" --> Cognito
    Cognito -- "ID Token" --> SecCfg

    WebCtrl --> OwnerSvc
    WebCtrl --> VisitSvc
    WebCtrl --> VetSvc
    WebCtrl --> RevSvc
    RestCtrl --> OwnerSvc
    RestCtrl --> VetSvc
    SecCfg -- "AOP" --> AuditSvc

    OwnerSvc --> AuditSvc
    OwnerSvc --> Repos
    VisitSvc --> AuditSvc
    VisitSvc --> Repos
    VetSvc --> Repos
    RevSvc --> DSConfig
    AuditSvc --> Repos
    OutboxRelay --> Repos
    OutboxRelay --> SnsAdapter
    MigSvc --> Repos
    MigSvc --> AuditSvc
    MigSvc --> DSConfig

    Repos --> DSConfig
    DSConfig -- "read-write" --> PGPrimary
    DSConfig -- "read-only" --> PGReplica
    SnsAdapter -- "AWS SDK v2" --> SNS
    Actuator --> Prometheus
```

## Dual Surface Area (DEC-002)

The application exposes two parallel surface areas:

| Surface | Base Path | Technology | Purpose |
|---|---|---|---|
| Thymeleaf UI | `/owners`, `/pets`, `/vets`, `/management` | Spring MVC `@Controller` | Staff-facing browser UI |
| REST API | `/api/v1/` | Spring MVC `@RestController` + OpenAPI 3 | Programmatic integrations, migration tooling |

Both surfaces share the same service layer. The REST layer was added in Phase 2 of the application's evolution without replacing the existing MVC UI.

## Key Architectural Patterns

### Transactional Outbox (DEC-003)

Domain events are written to the `outbox_events` table **within the same database transaction** as the business operation. A scheduled `OutboxRelayService` (5-second fixed delay) polls for `PENDING` events and publishes them to AWS SNS. This guarantees at-least-once delivery without distributed transactions.

```mermaid
sequenceDiagram
    actor Staff
    participant Svc as Service Layer
    participant DB as PostgreSQL
    participant Relay as OutboxRelayService
    participant SNS as AWS SNS

    Staff->>Svc: mutating operation
    activate Svc
    Note over Svc,DB: @Transactional BEGIN
    Svc->>DB: INSERT business entity
    Svc->>DB: INSERT outbox_events (PENDING)
    Note over Svc,DB: COMMIT
    deactivate Svc

    Note over Relay: Scheduled every 5s
    Relay->>DB: SELECT WHERE status='PENDING'
    DB-->>Relay: [OutboxEvent]
    Relay->>SNS: publish(topic, payload)
    SNS-->>Relay: messageId
    Relay->>DB: UPDATE status='PUBLISHED'
```

### Read Replica Routing (DEC-005)

`DataSourceConfig.RoutingDataSource` extends `AbstractRoutingDataSource`. At runtime it inspects `TransactionSynchronizationManager.isCurrentTransactionReadOnly()` and routes accordingly:

```mermaid
flowchart TD
    Tx["Spring Transaction Begins"]
    Tx --> ReadOnly{"isReadOnly?"}
    ReadOnly -- Yes --> Replica["Replica HikariCP Pool"]
    ReadOnly -- No --> Primary["Primary HikariCP Pool"]
    Replica --> PGReplica[("PostgreSQL Replica")]
    Primary --> PGPrimary[("PostgreSQL Primary")]
```

A `LazyConnectionDataSourceProxy` wraps the routing datasource so the routing key is evaluated **after** the transaction context is established.

### Immutable Audit Trail (DEC-006)

`AuditService.record()` is annotated with `@Transactional(propagation = Propagation.REQUIRES_NEW)`. Audit records are committed in an **independent transaction**, surviving even if the calling business transaction rolls back. This satisfies compliance requirements GR-010 and REQ-010.

### Caffeine In-Process Cache (DEC-012)

Reference data (vet list, pet types) is cached in-process using Caffeine with a 10-minute TTL. Cache eviction is scheduled rather than event-driven, meaning pods may serve slightly stale reference data between eviction cycles.

## Application Evolution

The codebase shows three distinct development phases:

| Phase | Description |
|---|---|
| Phase 1 | Classic Spring PetClinic with HSQLDB, Thymeleaf MVC, Owner/Pet/Visit/Vet domain |
| Phase 2 | Production hardening: PostgreSQL migration, AWS Cognito OIDC, REST API, transactional outbox, Caffeine cache, read-replica routing, audit trail |
| Phase 3 | M&A extension: LegalEntity, MigrationRun, MappingSpecification, ReconciliationQueryService (partially complete — see [Known Issues](../11-adr-records/index.md)) |

## Known Technical Debt

Several active technical debt items affect the architecture. The most critical:

- **TD-002**: Two `PetService` implementations exist (`service.owner` and `service.pet`) — the old version was not deleted during refactoring.
- **TD-008**: `MigrationOrchestrationService.startRun()` sets status to the string `'STARTED'`, which does not exist in `MigrationRun.Status` enum, bypassing the domain state machine entirely.
- **TD-009**: `ReconciliationQueryService` references schema columns (`migration_run_stats`, `migration_run_id`) that do not exist in any Flyway migration — reconciliation queries will fail at runtime.

See [Architecture Decision Records](../11-adr-records/index.md) for formal decisions and [Business Rules](../12-business-rules/index.md) for domain invariants.
