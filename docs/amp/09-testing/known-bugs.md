---
title: "Known Bugs Requiring Test Coverage"
description: "Critical and high-severity bugs identified by the Archaeologist that must be covered by tests before production deployment."
section: "09-testing"
order: 2
tags:
  - "aop"
  - "bugs"
  - "critical"
  - "high-severity"
  - "junit5"
  - "migration"
  - "outbox"
  - "state-machine"
  - "tech-debt"
  - "testcontainers"
  - "testing"
related:
  - "09-testing/index.md"
  - "02-architecture/index.md"
  - "03-domain-models/ma-entities.md"
  - "06-integrations/sns-outbox.md"
  - "07-security/audit-trail.md"
trace_id: "meta-20261201-170803-fea95a9f"
last_validated: "2026-12-01"
critical_bugs:
  - "TD-008"
  - "TD-009"
high_bugs:
  - "TD-001"
  - "TD-002"
  - "TD-003"
  - "TD-010"
  - "TD-011"
  - "TD-014"
diagram_recommendation: "Add flowchart showing red-green-refactor bug-fix workflow"
---

# Known Bugs Requiring Test Coverage

The following critical and high-severity bugs were identified during codebase analysis. Each requires a failing test to be written first (to confirm the bug), then a fix, then a passing test to confirm the fix.

## Critical Bugs

### TD-008 — `MigrationOrchestrationService` Uses Invalid Status String

**File:** `src/main/java/com/petclinic/service/migration/MigrationOrchestrationService.java`

`startRun()` calls `run.setStatus("STARTED")`, but `MigrationRun.Status` has no `STARTED` value. The valid values are `PENDING`, `RUNNING`, `COMPLETED`, `FAILED`, `ROLLED_BACK`. The service also bypasses the domain entity's `start()` method entirely, meaning the pre-load snapshot guard is never enforced.

**Failing test to write:**
```java
@Test
void startRun_usesRunningStatus_notStarted() {
    // Given a MigrationRun in PENDING state
    // When startRun() is called
    // Then status should be RUNNING, not throw an exception
    // (currently will fail because 'STARTED' is not a valid enum value)
}
```

**Fix:** Replace `run.setStatus("STARTED")` with `run.start()` (the domain method), which transitions to `RUNNING` and enforces the pre-load snapshot invariant.

---

### TD-009 — `ReconciliationQueryService` References Non-Existent Schema Objects

**File:** `src/main/java/com/petclinic/service/migration/ReconciliationQueryService.java`

SQL queries reference `migration_run_stats` table and `migration_run_id` column on `pets` and `visits` tables. Neither exists in the Flyway migrations (V1, V2, V3). All reconciliation queries will fail at runtime with `PSQLException: relation does not exist`.

**Failing test to write:**
```java
@SpringBootTest
@Testcontainers
class ReconciliationQueryServiceIntegrationTest {
    @Test
    void compareRowCounts_doesNotThrowSqlException() {
        // This test will fail until the schema is fixed
        assertThatNoException().isThrownBy(() ->
            reconciliationQueryService.compareRowCounts("run-001", "owners"));
    }
}
```

**Fix:** Add a Flyway migration (V4) that creates `migration_run_stats` and adds `migration_run_id` columns to `pets` and `visits`.

---

## High-Severity Bugs

| ID | Bug | Test Type | Fix Summary |
|---|---|---|---|
| TD-001 | Double-auditing: AOP + direct call both fire | Unit | Remove direct `auditService.record()` calls from services; rely on AOP only (or vice versa) |
| TD-002 | Two `PetService` implementations active simultaneously | Integration | Delete `service.owner.PetService`; consolidate to `service.pet.PetService` |
| TD-003 | Two `MigrationRunRepository` beans conflict | Integration | Delete `service.migration.MigrationRunRepository`; use `infrastructure.persistence` version only |
| TD-010 | `OutboxRelayService` uses string literals instead of `OutboxEvent.Status` enum | Unit | Replace string literals with enum references |
| TD-011 | `OutboxRelayService` bypasses `OutboxEvent` behaviour methods | Unit | Use `markPublished()`, `recordFailure()`, `moveToDeadLetter()` instead of setters |
| TD-014 | `AuditAspect` pointcut references wrong `PetService` package | Unit | Fix pointcut expression to `com.petclinic.service.pet.PetService` |
