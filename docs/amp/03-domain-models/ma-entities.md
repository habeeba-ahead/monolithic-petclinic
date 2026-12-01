---
title: "Domain Models — M&A Integration Entities"
description: "Detailed documentation of the M&A-specific domain aggregates: LegalEntity, MigrationRun, MappingSpecification, OutboxEvent, and AuditEvent, including state machine diagrams."
section: "03-domain-models"
order: 2
tags:
  - "audit"
  - "classDiagram"
  - "domain-models"
  - "legal-entity"
  - "m&a"
  - "mapping-specification"
  - "migration-run"
  - "outbox"
  - "state-machine"
  - "stateDiagram"
  - "technical-debt"
related:
  - "03-domain-models/index.md"
  - "06-integrations/sns-outbox.md"
  - "07-security/audit-trail.md"
  - "09-testing/known-bugs.md"
  - "02-architecture/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "classDiagram"
  - "stateDiagram-v2"
last_validated: "2026-12-01"
technical_debt_refs:
  - "TD-001"
  - "TD-008"
  - "TD-010"
  - "TD-011"
  - "TD-014"
security_finding_refs:
  - "F-004"
---

# Domain Models — M&A Integration Entities

The M&A extension (Phase 3) introduced four new domain aggregates to support post-acquisition data consolidation: `LegalEntity`, `MigrationRun`, `MappingSpecification`, and the cross-cutting `OutboxEvent` and `AuditEvent` entities.

## Class Hierarchy Overview

```mermaid
classDiagram
    class LegalEntity {
        +Long id
        +String legalName
        +String registrationNumber
        +String jurisdiction
        +Status status
        +LocalDate acquiredOn
        +String sourceSystemRef
        +markAcquired(LocalDate) void
        +retire() void
        +recordSourceSystemRef(String) void
        +isActive() boolean
        +isAcquired() boolean
        +isRetired() boolean
    }
    class MigrationRun {
        +String runId
        +String sourceEntity
        +String mappingSpecificationId
        +Status status
        +boolean dryRun
        +Instant startedAt
        +Instant finishedAt
        +String preLoadSnapshotRef
        +start() void
        +complete() void
        +fail() void
        +rollback() void
        +recordPreLoadSnapshot(String) void
    }
    class MappingSpecification {
        +String specificationId
        +String sourceEntity
        +int version
        +Status status
        +String approvedBy
        +Instant approvedAt
        +submitForReview() void
        +approve(String) void
        +supersede() void
        +isApproved() boolean
    }
    class OutboxEvent {
        +String eventId
        +String topic
        +String eventType
        +String schemaVersion
        +String payload
        +Status status
        +Instant createdAt
        +Instant publishedAt
        +int attempts
        +markPublished() void
        +recordFailure() void
        +moveToDeadLetter() void
        +isPending() boolean
    }
    class AuditEvent {
        +String auditEventId
        +String userId
        +String action
        +String entityType
        +String entityId
        +Instant occurredAt
        +String correlationId
        +record()$ AuditEvent
    }
    MigrationRun --> MappingSpecification : uses
```

## LegalEntity Aggregate

`LegalEntity` represents an acquired business entity. It is referenced by `Owner.legalEntityId` and `Visit.legalEntityId` to enable post-acquisition financial attribution and reporting by acquired entity.

### LegalEntity State Machine

```mermaid
stateDiagram-v2
    [*] --> ACTIVE : created
    ACTIVE --> ACQUIRED : markAcquired(date)
    ACTIVE --> RETIRED : retire()
    ACQUIRED --> RETIRED : retire()
    RETIRED --> [*]
```

| Status | Meaning |
|---|---|
| `ACTIVE` | Operating independently |
| `ACQUIRED` | Acquisition completed; data migration in progress |
| `RETIRED` | No longer active; historical record only |

**Security note (F-004):** `legalEntityId` is currently client-bindable in `OwnerCommand` and `VisitCommand`. Staff users should not be able to set this field — it should be restricted to `ROLE_MANAGEMENT` and validated that the target entity exists and is not `RETIRED`.

## MigrationRun Aggregate

`MigrationRun` orchestrates a single data load from a source system. It enforces a state machine via guard methods that throw `IllegalStateException` on invalid transitions.

### MigrationRun State Machine

```mermaid
stateDiagram-v2
    [*] --> PENDING : created
    PENDING --> RUNNING : start()
    RUNNING --> COMPLETED : complete()
    RUNNING --> FAILED : fail()
    COMPLETED --> ROLLED_BACK : rollback()
    FAILED --> ROLLED_BACK : rollback()
    ROLLED_BACK --> [*]
```

**Pre-load snapshot gate:** `start()` requires a `preLoadSnapshotRef` to be set before a non-dry-run migration can begin. This ensures a rollback point exists before data is modified.

> ⚠ **TD-008 (Critical):** `MigrationOrchestrationService.startRun()` sets status to the string literal `'STARTED'`, which does not exist in `MigrationRun.Status`. The service bypasses the domain state machine entirely by calling setters directly. Domain invariants are never enforced at runtime.

## MappingSpecification Aggregate

`MappingSpecification` is a versioned, approval-gated field mapping document. A `MigrationRun` can only start if its referenced `MappingSpecification` is in `APPROVED` status.

### MappingSpecification State Machine

```mermaid
stateDiagram-v2
    [*] --> DRAFT : created
    DRAFT --> UNDER_REVIEW : submitForReview()
    UNDER_REVIEW --> APPROVED : approve(approvedBy)
    UNDER_REVIEW --> DRAFT : rejected (back to draft)
    APPROVED --> SUPERSEDED : supersede()
    SUPERSEDED --> [*]
```

## OutboxEvent Entity

`OutboxEvent` implements the transactional outbox pattern. It is written within the same database transaction as the business operation and later relayed to AWS SNS by `OutboxRelayService`.

### OutboxEvent State Machine

```mermaid
stateDiagram-v2
    [*] --> PENDING : created in business tx
    PENDING --> PUBLISHED : markPublished()
    PENDING --> PENDING : recordFailure() attempts++
    PENDING --> DEAD_LETTER : moveToDeadLetter() after maxAttempts
    PUBLISHED --> [*]
    DEAD_LETTER --> [*]
```

| Field | Description |
|---|---|
| `topic` | SNS topic name (e.g., `visit.created`) |
| `eventType` | Event type string (e.g., `VISIT_RECORDED`) |
| `schemaVersion` | Schema version for consumer compatibility |
| `payload` | JSON string of the event body |
| `attempts` | Retry counter; promoted to `DEAD_LETTER` after `maxAttempts` |

> ⚠ **TD-010 / TD-011:** `OutboxRelayService` uses string literals `'PENDING'`, `'PUBLISHED'`, `'DEAD_LETTER'` instead of the `OutboxEvent.Status` enum, and calls setters directly instead of the domain behaviour methods (`markPublished()`, `recordFailure()`, `moveToDeadLetter()`). This bypasses domain invariants and creates a type-safety gap.

## AuditEvent Entity

`AuditEvent` is an **immutable** record of a business action. It is created via the static factory method `AuditEvent.record(userId, action, entityType, entityId, correlationId)` and persisted by `AuditService` in a `REQUIRES_NEW` transaction.

| Field | Description |
|---|---|
| `auditEventId` | UUID primary key |
| `userId` | Cognito subject claim of the acting user |
| `action` | Action name (e.g., `OWNER_REGISTERED`, `VISIT_RECORDED`) |
| `entityType` | Affected entity type (e.g., `Owner`, `Visit`) |
| `entityId` | String representation of the affected entity's ID |
| `occurredAt` | `Instant` timestamp of the event |
| `correlationId` | MDC correlation ID for end-to-end tracing |

Audit events are indexed by `entity_type + entity_id` and by `user_id + occurred_at` to support compliance queries.

> ⚠ **TD-001:** Both `AuditAspect` (AOP) and the service methods call `AuditService.record()` directly, generating **two audit entries per mutation**. The AOP pointcuts for `PetService` also reference the wrong package path, silently dropping pet mutation audit coverage (TD-014).

See [Core Clinic Domain Models](./index.md) for the Owner, Pet, Visit, and Vet entities.
