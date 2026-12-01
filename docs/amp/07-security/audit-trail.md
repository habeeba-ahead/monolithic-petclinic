---
title: "Audit Trail"
description: "How the immutable audit trail is implemented using AuditService with REQUIRES_NEW transaction propagation and AOP-based interception."
section: "07-security"
order: 3
tags:
  - "aop"
  - "audit"
  - "cloudwatch"
  - "compliance"
  - "correlation-id"
  - "immutable"
  - "mdc"
  - "requires-new"
  - "security"
  - "technical-debt"
  - "transactions"
related:
  - "07-security/index.md"
  - "03-domain-models/ma-entities.md"
  - "05-data-layer/repositories.md"
  - "02-architecture/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "sequenceDiagram"
last_validated: "2026-12-01"
compliance_refs:
  - "GR-010"
  - "REQ-010"
adr_references:
  - "DEC-006"
technical_debt_refs:
  - "TD-001"
  - "TD-014"
---

# Audit Trail

The application maintains an immutable audit trail in the `audit_events` table. Every mutating business operation (owner registration, pet add/update, visit recording, revenue access, migration run start) produces an `AuditEvent` record. Audit records are written in an independent database transaction so they survive even if the calling business transaction rolls back (DEC-006, GR-010, REQ-010).

## Audit Event Flow

```mermaid
sequenceDiagram
    participant SVC as Service Method
    participant AS as AuditService
    participant DB as PostgreSQL
    participant AOP as AuditAspect

    SVC->>DB: BEGIN (business transaction)
    SVC->>DB: INSERT business data
    SVC->>AS: record(userId, action, entityType, entityId, correlationId)
    AS->>DB: BEGIN (REQUIRES_NEW)
    AS->>DB: INSERT INTO audit_events
    DB-->>AS: ok
    AS->>DB: COMMIT (independent)
    DB-->>SVC: ok
    SVC->>DB: COMMIT (business transaction)

    Note over AOP: @AfterReturning pointcut fires
    AOP->>AS: record(userId, action, ...)
    AS->>DB: BEGIN (REQUIRES_NEW)
    AS->>DB: INSERT INTO audit_events
    DB-->>AS: ok
    AS->>DB: COMMIT
```

> **⚠️ Known Issue (TD-001):** Both `AuditAspect` (AOP) and the service methods call `AuditService.record()` directly. This produces **two audit entries per operation**. Additionally, `AuditAspect` pointcut expressions reference the wrong package path for `PetService` (`com.petclinic.service.owner.PetService` instead of `com.petclinic.service.pet.PetService`), so AOP-based audit coverage for pet mutations is silently dropped (TD-014). These issues must be resolved before the audit trail can be considered reliable.

## AuditEvent Schema

| Column | Type | Description |
|---|---|---|
| `audit_event_id` | `varchar` PK | UUID generated at record time |
| `user_id` | `varchar` | Cognito subject (`sub`) claim of the acting user |
| `action` | `varchar` | Business action name (e.g. `OWNER_REGISTERED`, `VISIT_RECORDED`) |
| `entity_type` | `varchar` | Domain entity type (e.g. `Owner`, `Visit`) |
| `entity_id` | `varchar` | String representation of the entity's primary key |
| `occurred_at` | `timestamptz` | UTC timestamp of the event |
| `correlation_id` | `varchar` | MDC correlation ID for end-to-end tracing |

## Correlation ID Propagation

Services extract `correlationId` from SLF4J MDC (falling back to a new UUID if absent) and pass it to both `AuditService.record()` and outbox event payloads. This enables cross-system tracing: a single HTTP request can be traced from the web controller through the audit log and into the SNS event payload.

## Compliance Notes

- Audit records are written with `Propagation.REQUIRES_NEW`, ensuring they are committed even when the business transaction rolls back.
- The `audit_events` table has no `UPDATE` or `DELETE` grants in the application role (pending F-001 remediation), making records tamper-evident at the database level.
- The CloudWatch log group `/petclinic/audit` retains structured JSON audit log lines for 2,555 days (7 years). CMK encryption for this log group is an open low-severity finding (F-010).
