---
title: "Domain Models — Core Clinic Domain"
description: "Entity-relationship diagram and detailed descriptions of the core clinic domain aggregates: Owner, Pet, PetType, Visit, Vet, and Specialty."
section: "03-domain-models"
order: 1
tags:
  - "aggregates"
  - "citext"
  - "classDiagram"
  - "ddd"
  - "domain-models"
  - "entities"
  - "erd"
  - "jpa"
  - "legal-entity"
  - "numeric"
  - "owner"
  - "pet"
  - "postgresql"
  - "vet"
  - "visit"
  - "yearly-revenue"
related:
  - "03-domain-models/ma-entities.md"
  - "05-data-layer/index.md"
  - "05-data-layer/schema.md"
  - "04-api-reference/owners-rest.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "erDiagram"
  - "classDiagram"
last_validated: "2026-12-01"
adr_references:
  - "DEC-007"
  - "DEC-011"
---

# Domain Models — Core Clinic Domain

The PetClinic domain is organized into **DDD aggregates**. Each aggregate root controls mutations to its child entities. The domain layer (`com.petclinic.domain`) contains pure JPA entities with no Spring service dependencies.

## Full Entity-Relationship Diagram

```mermaid
erDiagram
    OWNERS {
        bigint id PK
        varchar first_name
        citext last_name
        varchar address
        varchar city
        varchar telephone
        bigint legal_entity_id FK
    }
    PETS {
        bigint id PK
        varchar name
        date birth_date
        bigint type_id FK
        bigint owner_id FK
    }
    TYPES {
        bigint id PK
        varchar name
    }
    VISITS {
        bigint id PK
        bigint pet_id FK
        date visit_date
        varchar description
        numeric cost
        bigint legal_entity_id FK
    }
    VETS {
        bigint id PK
        varchar first_name
        varchar last_name
    }
    SPECIALTIES {
        bigint id PK
        varchar name
    }
    VET_SPECIALTIES {
        bigint vet_id FK
        bigint specialty_id FK
    }
    LEGAL_ENTITIES {
        bigint id PK
        varchar legal_name
        varchar registration_number
        varchar jurisdiction
        varchar status
        date acquired_on
    }
    OUTBOX_EVENTS {
        varchar event_id PK
        varchar topic
        varchar event_type
        varchar schema_version
        text payload
        varchar status
        timestamptz created_at
        int attempts
    }
    AUDIT_EVENTS {
        varchar audit_event_id PK
        varchar user_id
        varchar action
        varchar entity_type
        varchar entity_id
        timestamptz occurred_at
        varchar correlation_id
    }
    MIGRATION_RUNS {
        varchar run_id PK
        varchar source_entity
        varchar mapping_specification_id FK
        varchar status
        boolean dry_run
        timestamptz started_at
    }
    MAPPING_SPECIFICATIONS {
        varchar specification_id PK
        varchar source_entity
        int version
        varchar status
        varchar approved_by
    }
    RECONCILIATION_REPORTS {
        varchar report_id PK
        varchar run_id FK
        varchar entity_type
        bigint source_count
        bigint target_count
        bigint orphan_count
        numeric revenue_variance
    }
    ID_CROSS_REFERENCES {
        bigint id PK
        varchar run_id FK
        varchar source_system
        varchar entity_type
        varchar source_id
        varchar target_id
    }

    OWNERS ||--o{ PETS : "owns"
    PETS }o--|| TYPES : "is of"
    PETS ||--o{ VISITS : "has"
    VETS ||--o{ VET_SPECIALTIES : "has"
    SPECIALTIES ||--o{ VET_SPECIALTIES : "assigned to"
    LEGAL_ENTITIES ||--o{ OWNERS : "attributes"
    LEGAL_ENTITIES ||--o{ VISITS : "attributes"
    MIGRATION_RUNS }o--|| MAPPING_SPECIFICATIONS : "uses"
    MIGRATION_RUNS ||--o{ RECONCILIATION_REPORTS : "produces"
    MIGRATION_RUNS ||--o{ ID_CROSS_REFERENCES : "tracks"
```

## Owner Aggregate (DEC-011)

`Owner` is the **aggregate root** for the owner/pet bounded context. All pet mutations must flow through `Owner` methods — `Pet` mutation methods (`rename`, `changeBirthDate`, `changeType`) are **package-private** and cannot be called from outside the `domain.owner` package.

```mermaid
classDiagram
    class Owner {
        +Long id
        +String firstName
        +String lastName
        +String address
        +String city
        +String telephone
        +Long legalEntityId
        +List~Pet~ pets
        +addPet(Pet) void
        +updatePet(Long, String, LocalDate, PetType) void
        +findPetByName(String) Optional~Pet~
        +findPetById(Long) Optional~Pet~
        +hasPetWithName(String) boolean
        +updateContactDetails(OwnerCommand) void
        +attributeToLegalEntity(Long) void
    }
    class Pet {
        +Long id
        +String name
        +LocalDate birthDate
        +PetType type
        ~rename(String) void
        ~changeBirthDate(LocalDate) void
        ~changeType(PetType) void
    }
    class PetType {
        +Long id
        +String name
        +rename(String) void
    }
    Owner "1" *-- "0..*" Pet : owns
    Pet "*" --> "1" PetType : is of
```

**Invariant enforced by `Owner`:** No two pets belonging to the same owner may share the same name (case-insensitive). `Owner.addPet()` throws `DuplicatePetNameException` if violated.

**Cascade:** `Owner` cascades all JPA operations (`CascadeType.ALL`) to its `pets` collection. Pets are never persisted independently.

## Visit Entity

`Visit` records a clinical appointment. It is **not** part of the Owner aggregate — it references a pet by foreign key (`pet_id`) rather than through the Owner's collection. This allows visits to be queried independently for revenue reporting.

| Field | Type | Constraint |
|---|---|---|
| `id` | `bigint` | `GENERATED ALWAYS AS IDENTITY` |
| `petId` | `bigint` | FK → `pets.id` |
| `visitDate` | `date` | Not null |
| `description` | `varchar` | Not blank, max 255 |
| `cost` | `NUMERIC(12,2)` | `@DecimalMin("0.00")` |
| `legalEntityId` | `bigint` | FK → `legal_entities.id` (nullable) |

The `cost` column uses `NUMERIC(12,2)` (not `FLOAT`) to avoid floating-point rounding errors in financial calculations (DEC-007).

## Vet Aggregate

`Vet` owns a `Set<Specialty>` via a many-to-many join table (`vet_specialties`). Specialties are managed through `Vet.assignSpecialty()` and `Vet.removeSpecialty()`. The vet list is served from a Caffeine cache (10-min TTL) to avoid repeated database queries for this read-heavy, write-rare reference data.

```mermaid
classDiagram
    class Vet {
        +Long id
        +String firstName
        +String lastName
        +Set~Specialty~ specialties
        +assignSpecialty(Specialty) void
        +removeSpecialty(Specialty) void
        +hasSpecialties() boolean
        +listSpecialtiesSorted() List~Specialty~
    }
    class Specialty {
        +Long id
        +String name
        +rename(String) void
    }
    Vet "*" --> "*" Specialty : has
```

## YearlyRevenue (Read Model Projection)

`YearlyRevenue` is an **immutable value object** — it is never persisted directly. `RevenueRepository` uses a JPQL constructor expression to project it from the `visits` table:

```java
@Query("SELECT new com.petclinic.domain.revenue.YearlyRevenue(YEAR(v.visitDate), SUM(v.cost)) "
     + "FROM Visit v GROUP BY YEAR(v.visitDate)")
List<YearlyRevenue> findYearlyRevenue();
```

The constructor enforces domain invariants: year must be positive, amount must be non-negative.

## PostgreSQL Schema Choices (DEC-007)

| Choice | Rationale |
|---|---|
| `CITEXT` for `owners.last_name` | Case-insensitive last-name search without `LOWER()` function indexes |
| `NUMERIC(12,2)` for `visits.cost` | Exact decimal arithmetic for financial amounts |
| `GENERATED ALWAYS AS IDENTITY` | Standard SQL identity columns replacing HSQLDB `INTEGER IDENTITY` |
| `CREATE EXTENSION citext` | Required in V1 migration before `CITEXT` columns can be created |

See [Data Layer](../05-data-layer/index.md) for full migration history and [Domain Models — M&A Entities](./ma-entities.md) for the LegalEntity, MigrationRun, and MappingSpecification aggregates.
