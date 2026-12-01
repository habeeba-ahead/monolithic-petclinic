---
title: "Data Layer Overview"
description: "Database design, Flyway migrations, JPA repository patterns, dual-datasource routing, and caching strategy for PetClinic."
section: "05-data-layer"
order: 1
tags:
  - "caching"
  - "caffeine"
  - "data-layer"
  - "database"
  - "flowchart"
  - "flyway"
  - "hikaricp"
  - "jpa"
  - "lazy-connection"
  - "postgresql"
  - "read-replica"
  - "routing-datasource"
related:
  - "05-data-layer/schema.md"
  - "05-data-layer/repositories.md"
  - "03-domain-models/index.md"
  - "07-security/findings.md"
  - "02-architecture/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
adr_references:
  - "DEC-005"
technical_debt_refs:
  - "TD-012"
security_finding_refs:
  - "F-002"
---

# Data Layer Overview

PetClinic uses PostgreSQL as its sole persistence engine, accessed via Spring Data JPA / Hibernate. Schema evolution is managed by Flyway. A dual-datasource routing strategy separates read-write traffic (primary) from read-only reporting traffic (replica).

## Technology Stack

| Component | Technology |
|---|---|
| Database | PostgreSQL (CITEXT, NUMERIC, IDENTITY) |
| ORM | Spring Data JPA / Hibernate |
| Connection Pool | HikariCP (dual pool: primary + replica) |
| Schema Migration | Flyway (versioned migrations V1–V3) |
| In-Process Cache | Caffeine (`vets`, `petTypes` caches) |
| Reporting Queries | JdbcTemplate against replica datasource |

## Dual-DataSource Architecture

```mermaid
flowchart TD
    App["Spring Application"]
    LCP["LazyConnectionDataSourceProxy"]
    RDS["RoutingDataSource\n(AbstractRoutingDataSource)"]
    Primary[("PostgreSQL Primary\n(read-write)")]
    Replica[("PostgreSQL Replica\n(read-only)")]

    App --> LCP
    LCP --> RDS
    RDS -- "@Transactional\n(readOnly=false)" --> Primary
    RDS -- "@Transactional\n(readOnly=true)" --> Replica
```

`DataSourceConfig.RoutingDataSource` extends `AbstractRoutingDataSource` and inspects `TransactionSynchronizationManager.isCurrentTransactionReadOnly()` at connection acquisition time. `LazyConnectionDataSourceProxy` wraps the routing datasource to defer physical connection acquisition until after the transaction context is established — ensuring the routing key is evaluated correctly.

**Services that use the replica:**
- `RevenueService.listYearlyRevenue()` — annotated `@Transactional(readOnly = true)`
- `ReconciliationQueryService` — uses a `@Qualifier("replicaJdbcTemplate")` `JdbcTemplate` directly

## Repository Pattern

All data access is abstracted behind Spring Data JPA repository interfaces in `com.petclinic.infrastructure.persistence`. Custom queries use `@Query` with JPQL:

- **JOIN FETCH** to prevent N+1 (e.g., `OwnerRepository` fetches pets eagerly)
- **IN-clause batch loading** for visits by multiple pet IDs (`VisitRepository`)
- **JPQL constructor expressions** for read-model projections (`RevenueRepository` → `YearlyRevenue`)

## Caching

Caffeine in-process cache is configured for two reference datasets:

| Cache Name | Populated By | TTL / Eviction |
|---|---|---|
| `vets` | `VetService.findAllVets()` | Scheduled eviction every 10 min |
| `petTypes` | `PetService.findAllPetTypes()` | `@Cacheable` with scheduled `@CacheEvict` |

> **Note:** The cache is in-process (per-pod). In a multi-replica deployment, each pod maintains its own cache and may serve slightly stale reference data between eviction cycles. This is an accepted trade-off (DEC-012).

## Flyway Migrations

| Version | File | Purpose |
|---|---|---|
| V1 | `V1__initial_schema.sql` | Full initial schema: owners, pets, visits, vets, outbox, audit, migration tables |
| V2 | `V2__seed_dev_data.sql` | Dev/test seed data — **must not run in production** (see F-002) |
| V3 | `V3__legal_entity_attribution.sql` | Legal entity table, FK constraints, id_cross_references, reconciliation_reports |

Production Flyway locations: `classpath:db/migration` only. Dev/test profiles additionally include `classpath:db/seed`.

> ⚠️ **Known Issue (TD-012 / F-002):** `V2__seed_dev_data.sql` is currently located under `db/migration` rather than `db/seed`. It will execute in production unless Flyway locations are explicitly overridden in the production profile. This must be remediated before production deployment.

## Pages in This Section

- [Database Schema](./schema.md) — full ERD and table descriptions
- [Repository Reference](./repositories.md) — query patterns and custom JPQL
- [Flyway Migrations](./migrations.md) — migration history and conventions

See also [Domain Models](../03-domain-models/index.md) for JPA entity details.