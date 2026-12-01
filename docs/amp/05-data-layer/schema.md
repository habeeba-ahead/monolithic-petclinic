---
title: "Database Schema"
description: "Full PostgreSQL schema ERD, table descriptions, and key design decisions for PetClinic."
section: "05-data-layer"
order: 2
tags:
  - "audit"
  - "citext"
  - "database"
  - "erd"
  - "flyway"
  - "identity"
  - "legal-entity"
  - "migration-runs"
  - "numeric"
  - "outbox"
  - "postgresql"
  - "reconciliation"
  - "schema"
related:
  - "05-data-layer/index.md"
  - "03-domain-models/index.md"
  - "07-security/findings.md"
  - "05-data-layer/repositories.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "erDiagram"
last_validated: "2026-12-01"
adr_references:
  - "DEC-007"
  - "DEC-008"
consistency_note: "LEGAL_ENTITIES includes source_system_ref column absent from 03-domain-models/index.md ERD — reconcile"
---

# Database Schema

The PostgreSQL schema is managed exclusively via Flyway versioned migrations. The schema uses PostgreSQL-specific features: `CITEXT` for case-insensitive text search, `NUMERIC(12,2)` for monetary values, and `GENERATED ALWAYS AS IDENTITY` for surrogate keys.

## Entity-Relationship Diagram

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
        varchar source_system_ref
    }
    OUTBOX_EVENTS {
        varchar event_id PK
        varchar topic
        varchar event_type
        varchar schema_version
        text payload
        varchar status
        timestamptz created_at
        timestamptz published_at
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
        timestamptz finished_at
        varchar pre_load_snapshot_ref
    }
    MAPPING_SPECIFICATIONS {
        varchar specification_id PK
        varchar source_entity
        int version
        varchar status
        varchar approved_by
        timestamptz approved_at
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

## Key Design Decisions

### CITEXT for Case-Insensitive Search
`owners.last_name` uses the `CITEXT` extension, enabling case-insensitive `LIKE` queries without function-based indexes. The `CREATE EXTENSION IF NOT EXISTS citext` statement is in V1.

### NUMERIC(12,2) for Monetary Values
`visits.cost` uses `NUMERIC(12,2)` to avoid floating-point rounding errors in financial calculations. Revenue aggregation queries (`SUM(cost)`) produce exact decimal results.

### GENERATED ALWAYS AS IDENTITY
All surrogate primary keys use `GENERATED ALWAYS AS IDENTITY` (SQL standard, PostgreSQL 10+), replacing the HSQLDB-era `INTEGER IDENTITY` syntax.

### Legal Entity Attribution (V3)
`legal_entity_id` columns on `owners` and `visits` were added in V1 without FK constraints. V3 added the `legal_entities` table and retroactively applied FK constraints, allowing the migration job to populate attribution data before enforcing referential integrity (DEC-008).

### Outbox and Audit Tables
The `outbox_events` and `audit_events` tables are infrastructure tables managed by the application, not business domain tables. They should not be queried directly by external systems.