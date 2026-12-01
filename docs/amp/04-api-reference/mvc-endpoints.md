---
title: "MVC Endpoints (Thymeleaf UI)"
description: "Reference for all Thymeleaf MVC controller routes — owners, pets, visits, vets, and management."
section: "04-api-reference"
order: 4
tags:
  - "api"
  - "controllers"
  - "csrf"
  - "idor"
  - "management"
  - "mvc"
  - "owner"
  - "pet"
  - "sequenceDiagram"
  - "thymeleaf"
  - "vet"
  - "visit"
related:
  - "04-api-reference/index.md"
  - "07-security/findings.md"
  - "07-security/index.md"
  - "03-domain-models/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "sequenceDiagram"
last_validated: "2026-12-01"
security_finding_refs:
  - "F-003"
---

# MVC Endpoints (Thymeleaf UI)

The Thymeleaf MVC surface serves server-rendered HTML pages for browser-based workflows. All routes are under port 8080 and require Cognito OIDC authentication.

## Owner Routes

| Method | Path | Handler | Role | Description |
|---|---|---|---|---|
| `GET` | `/owners/new` | `OwnerController.initCreationForm` | STAFF | Blank owner registration form |
| `POST` | `/owners/new` | `OwnerController.processCreationForm` | STAFF | Submit new owner |
| `GET` | `/owners/find` | `OwnerController.initFindForm` | STAFF | Owner search form |
| `GET` | `/owners` | `OwnerController.processFindForm` | STAFF | Search results by last name |
| `GET` | `/owners/{ownerId}` | `OwnerController.showOwner` | STAFF | Owner detail with pets and visits |
| `GET` | `/owners/{ownerId}/edit` | `OwnerController.initUpdateOwnerForm` | STAFF | Pre-populated edit form |
| `POST` | `/owners/{ownerId}/edit` | `OwnerController.processUpdateOwnerForm` | STAFF | Submit owner update |

## Pet Routes

| Method | Path | Handler | Role | Description |
|---|---|---|---|---|
| `GET` | `/owners/{ownerId}/pets/new` | `PetController.initCreationForm` | STAFF | New pet form |
| `POST` | `/owners/{ownerId}/pets/new` | `PetController.processCreationForm` | STAFF | Submit new pet |
| `GET` | `/owners/{ownerId}/pets/{petId}/edit` | `PetController.initUpdateForm` | STAFF | Edit pet form |
| `POST` | `/owners/{ownerId}/pets/{petId}/edit` | `PetController.processUpdateForm` | STAFF | Submit pet update |

## Visit Routes

| Method | Path | Handler | Role | Description |
|---|---|---|---|---|
| `GET` | `/owners/{ownerId}/pets/{petId}/visits/new` | `VisitController.initNewVisitForm` | STAFF | New visit form |
| `POST` | `/owners/{ownerId}/pets/{petId}/visits/new` | `VisitController.processNewVisitForm` | STAFF | Submit new visit |
| `GET` | `/owners/{ownerId}/pets/{petId}/visits` | `VisitController.showVisits` | STAFF | Visit history for a pet |

> ⚠️ **Security Note (F-003):** `processNewVisitForm` does not currently verify that `petId` belongs to `ownerId`. An IDOR vulnerability exists where a staff user could record a visit against a pet belonging to a different owner by manipulating the URL. See [Security](../07-security/index.md).

## Vet Routes

| Method | Path | Handler | Role | Description |
|---|---|---|---|---|
| `GET` | `/vets` | `VetController.showVetList` | STAFF, MANAGEMENT | Vet directory |

## Management Routes

| Method | Path | Handler | Role | Description |
|---|---|---|---|---|
| `GET` | `/management/revenue` | `ManagementController.showRevenue` | MANAGEMENT only | Yearly revenue report |

## MVC Request Flow

```mermaid
sequenceDiagram
    actor Staff
    participant OC as OwnerController
    participant OS as OwnerService
    participant VS as VisitService
    participant DB as PostgreSQL

    Staff->>OC: GET /owners/{ownerId}
    OC->>OS: findById(ownerId)
    OS->>DB: SELECT owner + pets (JOIN FETCH)
    DB-->>OS: Owner with pets
    OS-->>OC: Owner
    OC->>VS: findVisitsByPetIds([petId1, petId2])
    VS->>DB: SELECT visits WHERE pet_id IN (...)
    DB-->>VS: List<Visit>
    VS-->>OC: Map<petId, visits>
    OC-->>Staff: Render owners/ownerDetails
```

## CSRF Protection

All `POST` forms include a CSRF token managed by `CookieCsrfTokenRepository`. The token is stored in a `XSRF-TOKEN` cookie and must be submitted as the `_csrf` form field or `X-XSRF-TOKEN` header.