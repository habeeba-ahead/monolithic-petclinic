---
title: "AWS SNS — Transactional Outbox Integration"
description: "How PetClinic publishes domain events to AWS SNS using the transactional outbox pattern — topics, message format, retry logic, and dead-letter handling."
section: "06-integrations"
order: 2
tags:
  - "aws"
  - "dead-letter"
  - "events"
  - "integrations"
  - "messaging"
  - "micrometer"
  - "outbox"
  - "retry"
  - "sequenceDiagram"
  - "sns"
  - "stateDiagram"
  - "technical-debt"
related:
  - "06-integrations/index.md"
  - "03-domain-models/ma-entities.md"
  - "08-operations/runbook.md"
  - "09-testing/known-bugs.md"
  - "05-data-layer/repositories.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "sequenceDiagram"
  - "stateDiagram-v2"
last_validated: "2026-12-01"
adr_references:
  - "DEC-003"
technical_debt_refs:
  - "TD-005"
  - "TD-007"
  - "TD-010"
  - "TD-011"
security_finding_refs:
  - "F-007"
---

# AWS SNS — Transactional Outbox Integration

PetClinic publishes domain events to AWS SNS using the **transactional outbox pattern** (DEC-003). Rather than publishing directly to SNS within a business transaction (which risks dual-write failures), events are written to the `outbox_events` table in the same database transaction as the business data. A scheduled `OutboxRelayService` polls for `PENDING` events and publishes them to SNS.

## SNS Topics

| Topic (logical name) | Environment Variable | Published When |
|---|---|---|
| `visit.created` | `SNS_TOPIC_VISIT_CREATED` | A new visit is recorded (`VisitService.recordVisit`) |
| `owner.updated` | `SNS_TOPIC_OWNER_UPDATED` | An owner is registered or updated (`OwnerService`) |
| `pet.updated` | `SNS_TOPIC_PET_UPDATED` | A pet is added or updated (`PetService`) |

## Message Format

Each SNS message is a JSON string payload with the following SNS message attributes:

| Attribute | Value | Description |
|---|---|---|
| `eventType` | e.g. `VISIT_RECORDED` | Discriminator for downstream consumers |
| `schemaVersion` | e.g. `1.0` | Schema version for consumer compatibility |
| `eventId` | UUID | Idempotency key |

Example payload (visit.created):
```json
{
  "eventId": "a1b2c3d4-...",
  "eventType": "VISIT_RECORDED",
  "schemaVersion": "1.0",
  "petId": 10,
  "visitDate": "2026-12-01",
  "description": "Annual checkup",
  "cost": "75.00",
  "legalEntityId": null,
  "correlationId": "req-uuid-..."
}
```

> ⚠️ **Known Issue (TD-005 / F-007):** Payloads are currently serialized using `String.format()` with a hand-rolled `escapeJson()` helper that only escapes backslashes and double-quotes. Control characters (newlines, tabs) in field values will produce invalid JSON. Remediation: use `Jackson ObjectMapper.writeValueAsString()` instead.

## Outbox Relay Flow

```mermaid
sequenceDiagram
    participant SVC as Service (e.g. VisitService)
    participant DB as PostgreSQL
    participant ORS as OutboxRelayService
    participant SNS as AWS SNS

    Note over SVC,DB: Business transaction (@Transactional)
    SVC->>DB: INSERT INTO visits (...)
    SVC->>DB: INSERT INTO outbox_events (status=PENDING)
    Note over SVC,DB: COMMIT

    loop Every 5 seconds
        ORS->>DB: SELECT * FROM outbox_events WHERE status='PENDING'
        DB-->>ORS: [OutboxEvent, ...]
        loop For each event
            ORS->>SNS: publish(topicArn, payload, attributes)
            alt Success
                SNS-->>ORS: messageId
                ORS->>DB: UPDATE outbox_events SET status='PUBLISHED'
                ORS->>ORS: Counter outbox.events.published++
            else Failure
                ORS->>DB: UPDATE outbox_events SET attempts=attempts+1
                ORS->>ORS: Counter outbox.events.failed++
                alt attempts >= maxAttempts
                    ORS->>DB: UPDATE outbox_events SET status='DEAD_LETTER'
                    ORS->>ORS: Counter outbox.events.dead_letter++
                end
            end
        end
    end
```

## OutboxEvent Lifecycle

```mermaid
stateDiagram-v2
    [*] --> PENDING : Event written\nwith business data
    PENDING --> PUBLISHED : SNS publish success
    PENDING --> PENDING : Publish failed\n(attempts < maxAttempts)
    PENDING --> DEAD_LETTER : attempts >= maxAttempts
    PUBLISHED --> [*]
    DEAD_LETTER --> [*]
```

## Retry Configuration

| Parameter | Default | Configuration |
|---|---|---|
| Poll interval | 5 seconds | `@Scheduled(fixedDelay = 5000)` |
| Max attempts | Configurable via `@Value` | `outbox.relay.max-attempts` |

## Micrometer Metrics

`OutboxRelayService` registers three Micrometer counters at startup:

| Metric | Description |
|---|---|
| `outbox.events.published` | Total events successfully published to SNS |
| `outbox.events.failed` | Total publish attempts that failed |
| `outbox.events.dead_letter` | Total events promoted to dead-letter status |

These metrics are scraped by Prometheus via `/actuator/prometheus` on the management port (9090).

## Known Issues

| ID | Description |
|---|---|
| TD-007 | Three SNS publisher implementations exist (`infrastructure.messaging.SnsPublisher`, `infrastructure.messaging.SnsEventPublisher`, `service.outbox.SnsSnsPublisherAdapter`). Only `SnsSnsPublisherAdapter` is used by `OutboxRelayService`. The other two appear redundant. |
| TD-010 | `OutboxRelayService` uses string literals `'PENDING'`, `'PUBLISHED'`, `'DEAD_LETTER'` instead of the `OutboxEvent.Status` enum, creating a type-safety gap. |
| TD-011 | `OutboxRelayService` sets fields via setters rather than calling `OutboxEvent.markPublished()`, `recordFailure()`, or `moveToDeadLetter()`, bypassing domain invariants. |