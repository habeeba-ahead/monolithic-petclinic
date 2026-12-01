---
title: "Module Structure and Package Layout"
description: "Detailed breakdown of every package and module in the PetClinic codebase, including key files, responsibilities, and inter-module dependencies."
section: "02-architecture"
order: 2
tags:
  - "architecture"
  - "archunit"
  - "dependency-rules"
  - "flyway"
  - "java"
  - "modules"
  - "packages"
  - "resource-files"
  - "spring-boot"
  - "structure"
related:
  - "02-architecture/index.md"
  - "05-data-layer/repositories.md"
  - "07-security/index.md"
  - "09-testing/known-bugs.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
technical_debt_refs:
  - "TD-001"
  - "TD-002"
  - "TD-003"
  - "TD-004"
  - "TD-012"
  - "TD-014"
---

# Module Structure and Package Layout

All application code lives under `com.petclinic` in a single Maven module. The package hierarchy directly mirrors the four-layer architecture.

## Package Tree

```
com.petclinic
├── PetClinicApplication.java          ← Bootstrap (@SpringBootApplication)
├── api
│   ├── controller                     ← Thymeleaf MVC controllers
│   │   ├── OwnerController.java
│   │   ├── PetController.java
│   │   ├── VisitController.java
│   │   ├── VetController.java
│   │   └── ManagementController.java
│   ├── rest                           ← JSON REST controllers (/api/v1)
│   │   ├── OwnerRestController.java
│   │   └── VetRestController.java
│   └── security                       ← Spring Security config + AOP audit
│       ├── SecurityConfig.java
│       └── AuditAspect.java
├── service
│   ├── owner                          ← Owner/Pet business logic + commands
│   │   ├── OwnerService.java
│   │   ├── PetService.java            ← ⚠ TD-002: duplicate, prefer service.pet
│   │   ├── OwnerCommand.java
│   │   ├── PetCommand.java            ← ⚠ TD-004: duplicate, prefer service.pet
│   │   └── PetTypeRepository.java     ← ⚠ misplaced, should be in infrastructure
│   ├── pet                            ← Canonical PetService (post-refactor)
│   │   ├── PetService.java
│   │   └── PetCommand.java
│   ├── visit
│   │   ├── VisitService.java
│   │   └── VisitCommand.java
│   ├── vet
│   │   └── VetService.java
│   ├── revenue
│   │   └── RevenueService.java
│   ├── audit
│   │   ├── AuditService.java
│   │   └── AuditEventRepository.java
│   ├── outbox
│   │   ├── OutboxRelayService.java
│   │   ├── SnsPublisher.java          ← Port (interface)
│   │   └── SnsSnsPublisherAdapter.java← Adapter (@Profile("!test"))
│   └── migration
│       ├── MigrationOrchestrationService.java
│       ├── ReconciliationQueryService.java
│       ├── MigrationRunRepository.java    ← ⚠ TD-003: duplicate
│       └── MappingSpecificationRepository.java
├── domain
│   ├── owner        → Owner, Pet, PetType
│   ├── visit        → Visit
│   ├── vet          → Vet, Specialty
│   ├── audit        → AuditEvent
│   ├── outbox       → OutboxEvent
│   ├── migration    → MigrationRun, MappingSpecification
│   ├── legalentity  → LegalEntity
│   └── revenue      → YearlyRevenue
└── infrastructure
    ├── config       → DataSourceConfig (RoutingDataSource, SnsClient)
    ├── messaging    → SnsPublisher, SnsEventPublisher
    └── persistence  → All JPA repositories
```

## Module Responsibilities

### Application Bootstrap

`PetClinicApplication` is annotated with `@SpringBootApplication`, `@EnableCaching`, `@EnableScheduling`, and `@EnableJpaAuditing`. It starts the embedded Tomcat server on port 8080 (configurable via `SERVER_PORT`).

### API — Web Controllers

Thymeleaf `@Controller` classes handle browser-facing form submissions and page rendering. They accept validated command objects and delegate all business logic to the service layer. No business logic lives in controllers.

### API — REST Controllers

`@RestController` classes under `/api/v1/` return JSON. They are documented with SpringDoc/OpenAPI 3 annotations (`@Tag`, `@Operation`, `@ApiResponse`). The Swagger UI is available at `/swagger-ui.html`.

### API — Security

`SecurityConfig` defines two `SecurityFilterChain` beans:

1. **Order 1 — Actuator chain**: Matches `/actuator/**`. Permits liveness/readiness probes; denies all other actuator endpoints from the main port.
2. **Order 2 — Application chain**: Handles all other requests. Enforces OAuth2 OIDC login via AWS Cognito. Maps `cognito:groups` claims to `ROLE_STAFF` / `ROLE_MANAGEMENT`.

`AuditAspect` uses `@AfterReturning` AOP pointcuts to record audit events on service method returns. **Note:** pointcut paths for `PetService` reference the old `service.owner` package (TD-001, TD-014) — pet mutation audit via AOP is currently silently dropped.

### Service Layer

Each service class owns its domain operations and transaction boundaries (`@Transactional`). Services write `OutboxEvent` rows and call `AuditService.record()` directly. The `OutboxRelayService` runs on a 5-second fixed-delay schedule.

### Domain Layer

Pure JPA entities with business behaviour methods. No Spring dependencies except JPA annotations. Aggregates enforce invariants via package-private mutation methods and guard clauses that throw `IllegalStateException` on invalid state transitions.

### Infrastructure Layer

- **`persistence`**: Spring Data JPA repositories with `@Query` JPQL for JOIN FETCH, batch IN-clause queries, and aggregate projections.
- **`config`**: `DataSourceConfig` wires two HikariCP pools and the `RoutingDataSource`. Also creates the `SnsClient` bean.
- **`messaging`**: `SnsPublisher` and `SnsEventPublisher` — concrete AWS SDK v2 components. `SnsSnsPublisherAdapter` (in `service.outbox`) is the port-and-adapter implementation used by `OutboxRelayService`.

## Dependency Rules

```mermaid
flowchart LR
    API --> Service
    Service --> Domain
    Service --> Infrastructure
    Infrastructure --> Domain
    API -. "must NOT" .-> Domain
    API -. "must NOT" .-> Infrastructure
    Domain -. "must NOT" .-> Service
    Domain -. "must NOT" .-> Infrastructure
```

The dependency rule is enforced by convention. Consider adding ArchUnit tests to fail the build on violations.

## Resource Files

| File | Purpose |
|---|---|
| `src/main/resources/application.yml` | Multi-profile configuration (default, dev, test, prod) |
| `src/main/resources/db/migration/V1__initial_schema.sql` | Full initial PostgreSQL schema |
| `src/main/resources/db/migration/V2__seed_dev_data.sql` | Dev/test seed data (**⚠ must not run in prod** — see TD-012, F-002) |
| `src/main/resources/db/migration/V3__legal_entity_attribution.sql` | Legal entity tables, FK constraints, reconciliation tables |
