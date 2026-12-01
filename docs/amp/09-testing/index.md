---
title: "Testing Strategy"
description: "Test pyramid, testing patterns, coverage gaps, and guidance for testing the PetClinic M&A platform."
section: "09-testing"
order: 1
tags:
  - "coverage"
  - "flyway"
  - "integration-tests"
  - "junit5"
  - "mockito"
  - "routing-datasource"
  - "spring-boot-test"
  - "test-pyramid"
  - "testcontainers"
  - "testing"
  - "unit-tests"
  - "webmvctest"
related:
  - "09-testing/known-bugs.md"
  - "03-domain-models/ma-entities.md"
  - "05-data-layer/index.md"
  - "10-cicd/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
technical_debt_refs:
  - "TD-013"
coverage_gap: "No test files present in codebase snapshot"
---

# Testing Strategy

The PetClinic M&A platform is a Spring Boot 3 / Java 21 application. The recommended test strategy follows the standard test pyramid: a broad base of unit tests, a middle layer of Spring integration tests, and a narrow top of end-to-end tests.

> **⚠️ Current State (TD-013):** No test files are present in the provided codebase snapshot. Given the complexity of the outbox relay, reconciliation queries, dual-datasource routing, and migration state machine, the absence of test coverage is a significant risk — particularly for the critical bugs identified in TD-008 and TD-009. Establishing a test suite is a prerequisite for safe production deployment.

## Test Pyramid

```mermaid
flowchart TD
    subgraph Pyramid
        E2E["End-to-End Tests\n(Selenium / REST Assured)\nFew, slow, high confidence"]
        Integration["Integration Tests\n(@SpringBootTest + Testcontainers)\nMedium count, medium speed"]
        Unit["Unit Tests\n(JUnit 5 + Mockito)\nMany, fast, isolated"]
    end

    Unit --> Integration --> E2E
```

## Unit Tests

Unit tests should cover all domain entities, service methods, and command validation without starting a Spring context.

### Domain Entity State Machines

The most critical unit tests are for the domain state machines, which have known bugs:

- **`MigrationRun`** (TD-008): `MigrationOrchestrationService.startRun()` sets status to the string `'STARTED'`, which does not exist in `MigrationRun.Status`. Unit tests must verify that `start()`, `complete()`, `fail()`, and `rollback()` enforce valid transitions and throw `IllegalStateException` on invalid ones.
- **`OutboxEvent`** (TD-011): `OutboxRelayService` bypasses `markPublished()`, `recordFailure()`, and `moveToDeadLetter()` by using setters directly. Unit tests must verify the behaviour methods enforce correct state transitions.

```java
// Example: MigrationRun state machine test
@Test
void startRun_transitionsFromPendingToRunning() {
    MigrationRun run = new MigrationRun(/* ... */);
    assertThat(run.getStatus()).isEqualTo(MigrationRun.Status.PENDING);
    run.start();
    assertThat(run.getStatus()).isEqualTo(MigrationRun.Status.RUNNING);
}

@Test
void startRun_throwsWhenAlreadyRunning() {
    MigrationRun run = new MigrationRun(/* ... */);
    run.start();
    assertThatThrownBy(run::start)
        .isInstanceOf(IllegalStateException.class);
}
```

### Service Layer Unit Tests

Service tests should mock all repository and external dependencies:

```java
@ExtendWith(MockitoExtension.class)
class OwnerServiceTest {
    @Mock OwnerRepository ownerRepository;
    @Mock OutboxEventRepository outboxEventRepository;
    @Mock AuditService auditService;
    @InjectMocks OwnerService ownerService;

    @Test
    void registerOwner_savesOwnerAndPublishesOutboxEvent() { /* ... */ }
}
```

## Integration Tests

Integration tests use `@SpringBootTest` with Testcontainers to spin up a real PostgreSQL instance. This is essential for:

- Verifying Flyway migrations apply cleanly.
- Testing the `RoutingDataSource` read-replica routing (DEC-005).
- Verifying `ReconciliationQueryService` SQL queries against the actual schema (TD-009 — queries reference non-existent tables).

```java
@SpringBootTest
@Testcontainers
class OwnerRepositoryIntegrationTest {
    @Container
    static PostgreSQLContainer<?> postgres =
        new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
    }

    @Test
    void flyway_migrationsApplyCleanly() { /* assert schema exists */ }
}
```

## Controller Tests (MockMvc)

Controller tests use `@WebMvcTest` with mocked service dependencies to verify HTTP routing, request binding, validation, and security rules:

```java
@WebMvcTest(OwnerController.class)
@WithMockUser(roles = "STAFF")
class OwnerControllerTest {
    @Autowired MockMvc mockMvc;
    @MockBean OwnerService ownerService;

    @Test
    void getOwnerForm_requiresAuthentication() throws Exception {
        mockMvc.perform(get("/owners/new"))
            .andExpect(status().isOk());
    }
}
```

## Priority Test Coverage Areas

Given the known critical bugs, the following areas must be covered first:

| Priority | Area | Reason |
|---|---|---|
| P0 | `MigrationRun` state machine | TD-008: `STARTED` status bug will cause runtime failure |
| P0 | `ReconciliationQueryService` SQL | TD-009: Queries reference non-existent tables |
| P0 | `OutboxRelayService` relay loop | Core reliability mechanism with no test coverage |
| P1 | `RoutingDataSource` read/write routing | DEC-005: Dual-datasource routing is complex and untested |
| P1 | `AuditAspect` pointcut paths | TD-014: Broken pointcut silently drops pet audit coverage |
| P1 | `VisitController` IDOR check | F-003: Pet ownership not verified |
| P2 | `OwnerService` / `PetService` duplication | TD-002: Two implementations; only one should be active |

## Test Data Management

- **Dev/test profiles** load `V2__seed_dev_data.sql` via Flyway from `classpath:db/seed`.
- **Integration tests** should use Testcontainers with a fresh PostgreSQL container per test class, applying only `classpath:db/migration` (no seed data) to test against a clean schema.
- **Unit tests** use in-memory mocks and do not require a database.
