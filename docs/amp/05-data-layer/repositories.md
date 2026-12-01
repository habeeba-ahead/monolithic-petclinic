---
title: "Repository Reference"
description: "Spring Data JPA repository interfaces, custom JPQL queries, and data access patterns used in PetClinic."
section: "05-data-layer"
order: 3
tags:
  - "audit"
  - "data-layer"
  - "flowchart"
  - "in-clause"
  - "join-fetch"
  - "jpa"
  - "jpql"
  - "n+1"
  - "outbox"
  - "queries"
  - "repository"
  - "requires-new"
  - "spring-data"
related:
  - "05-data-layer/index.md"
  - "02-architecture/index.md"
  - "07-security/audit-trail.md"
  - "09-testing/known-bugs.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
technical_debt_refs:
  - "TD-003"
---

# Repository Reference

All data access is abstracted behind Spring Data JPA repository interfaces in `com.petclinic.infrastructure.persistence`. Each interface extends `JpaRepository<Entity, ID>` and adds custom `@Query` methods where needed.

## Data Access Pattern

```mermaid
flowchart TD
    SVC["Service Layer"]
    REPO["JPA Repository Interface"]
    JPQL["@Query JPQL"]
    DS["RoutingDataSource"]
    PG_P[("PostgreSQL Primary")]
    PG_R[("PostgreSQL Replica")]

    SVC -- "@Transactional" --> REPO
    REPO --> JPQL
    JPQL --> DS
    DS -- "readOnly=false" --> PG_P
    DS -- "readOnly=true" --> PG_R
```

## Repository Inventory

### OwnerRepository

`com.petclinic.infrastructure.persistence.OwnerRepository`

| Method | Query Strategy | Notes |
|---|---|---|
| `findByLastNameStartingWithIgnoreCase(prefix)` | JPQL with `CITEXT` | Case-insensitive prefix search |
| `findByIdWithPets(id)` | `JOIN FETCH o.pets p JOIN FETCH p.type` | Prevents N+1 on owner detail page |

### VisitRepository

`com.petclinic.infrastructure.persistence.VisitRepository`

| Method | Query Strategy | Notes |
|---|---|---|
| `findByPetIdIn(petIds)` | `WHERE v.petId IN :petIds` | Batch load visits for multiple pets in one query |
| `findByPetId(petId)` | Standard derived query | Single-pet visit history |

### VetRepository

`com.petclinic.infrastructure.persistence.VetRepository`

| Method | Query Strategy | Notes |
|---|---|---|
| `findAllWithSpecialties()` | `JOIN FETCH v.specialties` | Loads specialties in one query; result cached by `VetService` |

### OutboxEventRepository

`com.petclinic.infrastructure.persistence.OutboxEventRepository`

| Method | Query Strategy | Notes |
|---|---|---|
| `findPendingEvents(limit)` | `WHERE status = 'PENDING' ORDER BY created_at` | Polled by `OutboxRelayService` every 5 s |
| `markPublished(eventId, publishedAt)` | `@Modifying` JPQL update | Sets status to `PUBLISHED` |
| `incrementAttempts(eventId)` | `@Modifying` JPQL update | Increments retry counter |
| `markDeadLetter(eventId)` | `@Modifying` JPQL update | Sets status to `DEAD_LETTER` |

### RevenueRepository

`com.petclinic.infrastructure.persistence.RevenueRepository`

| Method | Query Strategy | Notes |
|---|---|---|
| `listYearlyRevenue()` | JPQL constructor expression: `new YearlyRevenue(YEAR(v.visitDate), SUM(v.cost))` | Returns immutable `YearlyRevenue` projections; routed to replica |

### MigrationRunRepository

`com.petclinic.infrastructure.persistence.MigrationRunRepository`

> ⚠️ **Known Issue (TD-003):** A duplicate `MigrationRunRepository` interface exists in `com.petclinic.service.migration`. Both extend `JpaRepository<MigrationRun, String>`. Spring may register both as beans, causing a conflict. The `service.migration` version should be deleted; only the `infrastructure.persistence` version should remain.

## Transaction Boundaries

All service methods that write data are annotated `@Transactional`. Read-only service methods use `@Transactional(readOnly = true)` to trigger replica routing. `AuditService.record()` uses `@Transactional(propagation = Propagation.REQUIRES_NEW)` to commit audit records independently of the calling transaction.

```mermaid
flowchart LR
    BizTx["Business @Transactional"]
    AuditTx["AuditService\n@Transactional REQUIRES_NEW"]
    OutboxWrite["OutboxEvent INSERT\n(same tx as business data)"]
    AuditWrite["AuditEvent INSERT\n(independent tx)"]

    BizTx --> OutboxWrite
    BizTx --> AuditTx
    AuditTx --> AuditWrite
```