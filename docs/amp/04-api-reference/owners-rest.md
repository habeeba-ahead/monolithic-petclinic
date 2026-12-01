---
title: "Owners REST API"
description: "REST endpoints for owner management under /api/v1/owners — request/response formats, validation rules, and error codes."
section: "04-api-reference"
order: 2
tags:
  - "api"
  - "audit"
  - "bean-validation"
  - "idor"
  - "legal-entity"
  - "openapi"
  - "outbox"
  - "owners"
  - "rest"
  - "sequenceDiagram"
  - "validation"
related:
  - "04-api-reference/index.md"
  - "07-security/findings.md"
  - "03-domain-models/index.md"
  - "06-integrations/sns-outbox.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "sequenceDiagram"
last_validated: "2026-12-01"
security_finding_refs:
  - "F-004"
  - "F-008"
---

# Owners REST API

Base path: `/api/v1/owners`  
Controller: `com.petclinic.api.rest.OwnerRestController`  
Required role: `ROLE_STAFF` or `ROLE_MANAGEMENT`

## Endpoints

### GET /api/v1/owners/{id}

Returns a single owner by ID, including their pets.

**Path Parameters**

| Parameter | Type | Description |
|---|---|---|
| `id` | `Long` | Owner primary key |

**Response: 200 OK**
```json
{
  "id": 1,
  "firstName": "Jane",
  "lastName": "Smith",
  "address": "123 Main St",
  "city": "Springfield",
  "telephone": "6085551234",
  "legalEntityId": null,
  "pets": [
    { "id": 10, "name": "Buddy", "birthDate": "2020-03-15", "type": "Dog" }
  ]
}
```

> ⚠️ **Security Note (F-008):** The endpoint currently returns the full JPA `Owner` entity, including `telephone`, `address`, and `legalEntityId`. A future hardening task will introduce a response DTO exposing only required fields. See [Security Findings](../07-security/index.md).

**Response: 404 Not Found** — owner does not exist.

---

### GET /api/v1/owners?lastName={prefix}

Searches owners by last-name prefix (case-insensitive via PostgreSQL `CITEXT`).

**Query Parameters**

| Parameter | Type | Required | Description |
|---|---|---|---|
| `lastName` | `String` | No | Last-name prefix filter. Empty string returns all owners. |

**Response: 200 OK** — array of owner objects (same schema as single-owner response).

> ⚠️ An empty `lastName` triggers `findAll()` with no pagination, returning all owners. Pagination will be added in a future release.

---

### POST /api/v1/owners

Registers a new owner.

**Request Body** (`application/json`)
```json
{
  "firstName": "Jane",
  "lastName": "Smith",
  "address": "123 Main St",
  "city": "Springfield",
  "telephone": "6085551234"
}
```

**Validation Rules (OwnerCommand)**

| Field | Constraint |
|---|---|
| `firstName` | `@NotBlank`, max 30 chars |
| `lastName` | `@NotBlank`, max 30 chars |
| `address` | `@NotBlank`, max 255 chars |
| `city` | `@NotBlank`, max 80 chars |
| `telephone` | `@Digits`, exactly 10 digits |

**Response: 201 Created** — the created owner object.

**Response: 400 Bad Request** — validation errors.

---

### PUT /api/v1/owners/{id}

Updates an existing owner's contact details.

**Path Parameters:** same as GET by ID.

**Request Body:** same schema as POST.

**Response: 200 OK** — the updated owner object.

**Response: 404 Not Found** — owner does not exist.

---

## Request/Response Flow

```mermaid
sequenceDiagram
    participant Client as REST Client
    participant RC as OwnerRestController
    participant OS as OwnerService
    participant DB as PostgreSQL
    participant SNS as AWS SNS (via Outbox)

    Client->>RC: POST /api/v1/owners {body}
    RC->>RC: Bean Validation (@Valid OwnerCommand)
    alt Validation fails
        RC-->>Client: 400 Bad Request
    end
    RC->>OS: registerOwner(command)
    OS->>DB: INSERT INTO owners
    OS->>DB: INSERT INTO outbox_events (PENDING)
    OS->>DB: INSERT INTO audit_events (REQUIRES_NEW)
    OS-->>RC: Owner entity
    RC-->>Client: 201 Created {owner}
    Note over DB,SNS: OutboxRelayService (async, 5s)
    DB-->>SNS: owner.updated event published
```

## legalEntityId Field

The `legalEntityId` field on `OwnerCommand` is reserved for M&A attribution. Per security finding F-004, this field **must not be set by STAFF users** via web binding. Only `ROLE_MANAGEMENT` flows and migration jobs may set this field, and the target `LegalEntity` must exist and have status `ACTIVE` or `ACQUIRED` (not `RETIRED`).

See [Business Rules — Legal Entity Attribution](../12-business-rules/index.md) for enforcement details.