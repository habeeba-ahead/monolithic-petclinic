---
title: "Vets REST API"
description: "REST endpoint for the veterinarian directory under /api/v1/vets."
section: "04-api-reference"
order: 3
tags:
  - "api"
  - "caching"
  - "caffeine"
  - "join-fetch"
  - "openapi"
  - "rest"
  - "sequenceDiagram"
  - "vets"
related:
  - "04-api-reference/index.md"
  - "05-data-layer/repositories.md"
  - "03-domain-models/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "sequenceDiagram"
last_validated: "2026-12-01"
---

# Vets REST API

Base path: `/api/v1/vets`  
Controller: `com.petclinic.api.rest.VetRestController`  
Required role: Any authenticated user (`ROLE_STAFF` or `ROLE_MANAGEMENT`)

## Endpoints

### GET /api/v1/vets

Returns the full list of veterinarians with their specialties.

**Response: 200 OK**
```json
[
  {
    "id": 1,
    "firstName": "James",
    "lastName": "Carter",
    "specialties": []
  },
  {
    "id": 2,
    "firstName": "Helen",
    "lastName": "Leary",
    "specialties": [
      { "id": 1, "name": "radiology" }
    ]
  }
]
```

**Caching:** Results are served from the in-process Caffeine cache (`vets` cache name) with a 10-minute TTL. The first request after cache eviction triggers a database query with `JOIN FETCH` to load specialties in a single round-trip.

```mermaid
sequenceDiagram
    participant Client as REST Client
    participant VRC as VetRestController
    participant VS as VetService
    participant Cache as Caffeine Cache
    participant DB as PostgreSQL

    Client->>VRC: GET /api/v1/vets
    VRC->>VS: findAllVets()
    VS->>Cache: lookup 'vets'
    alt Cache hit
        Cache-->>VS: List<Vet>
    else Cache miss
        VS->>DB: SELECT v, s FROM Vet v LEFT JOIN FETCH v.specialties s
        DB-->>VS: List<Vet>
        VS->>Cache: store 'vets'
    end
    VS-->>VRC: List<Vet>
    VRC-->>Client: 200 OK [vets array]
```

## Notes

- The vet list is read-only via the REST API. Vet management (adding/removing vets and specialties) is performed through the Thymeleaf UI or directly via database administration.
- Specialties are sorted alphabetically in the response (`Vet.listSpecialtiesSorted()`).
- Cache eviction runs on a fixed 10-minute schedule via `VetService.evictVetsCache()` (`@Scheduled`).