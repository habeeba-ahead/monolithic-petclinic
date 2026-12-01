---
title: "Security Findings & Remediation"
description: "Detailed remediation guidance for all open security findings from scan SCAN-7F3A9C21."
section: "07-security"
order: 2
tags:
  - "cloudwatch"
  - "csrf"
  - "cwe-1188"
  - "cwe-250"
  - "cwe-269"
  - "cwe-639"
  - "cwe-915"
  - "eks"
  - "findings"
  - "iam"
  - "idor"
  - "rds"
  - "remediation"
  - "s3"
  - "security"
  - "terraform"
related:
  - "07-security/index.md"
  - "05-data-layer/index.md"
  - "10-cicd/index.md"
  - "03-domain-models/ma-entities.md"
  - "04-api-reference/mvc-endpoints.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
scan_id: "SCAN-7F3A9C21"
open_findings_count: 12
medium_findings_count: 5
low_findings_count: 7
---

# Security Findings & Remediation

This page documents all findings from security scan **SCAN-7F3A9C21** (trace `meta-20261201-170803-fea95a9f`). The gate passed with a risk score of **17/18** (threshold 18). No critical or high findings were identified. All medium findings should be resolved before the next production release.

See [Security Overview](./index.md) for the authentication and authorization architecture.

## Finding Summary

```mermaid
flowchart LR
    subgraph Medium["Medium Severity (5)"]
        F001["F-001: RDS master\ncredentials"]
        F002["F-002: Seed migration\nin prod path"]
        F003["F-003: IDOR on\nVisitController"]
        F004["F-004: legalEntityId\nmass assignment"]
        F005["F-005: Wildcard\nIAM resources"]
    end
    subgraph Low["Low Severity (7)"]
        F006["F-006: Password\nin TF state"]
        F007["F-007: JSON\nescaping"]
        F008["F-008: Entity\nexposure in REST"]
        F009["F-009: Open DB\negress"]
        F010["F-010: Unencrypted\nlog groups"]
        F011["F-011: IMDSv2\nnot enforced"]
        F012["F-012: S3 TLS\npolicy missing"]
    end
```

## Medium Findings

### F-001 — Application Uses RDS Master Credentials (CWE-250)

**File:** `database.tf`

The Secrets Manager secret consumed by application pods contains the RDS master username and password. A SQL injection or credential leak would yield master-level database control.

**Remediation:**
1. Create a dedicated `petclinic_app` PostgreSQL role with `SELECT, INSERT, UPDATE, DELETE` on all application tables.
2. Create a `petclinic_readonly` role with `SELECT` only, for the replica connection.
3. Store these credentials in separate Secrets Manager secrets.
4. Update `database.tf` to provision the application secret with the non-master credentials.
5. Keep the master credential for break-glass and Flyway migration use only.

**Effort:** M

---

### F-002 — Dev Seed Migration in Production Flyway Path (CWE-1188)

**File:** `src/main/resources/db/migration/V2__seed_dev_data.sql`

The seed file's own header states it must not run in production, but it resides in `db/migration`, which the `prod` profile loads. This will insert fictional owner/pet/visit records into production on every fresh deployment.

**Remediation:**
```bash
git mv src/main/resources/db/migration/V2__seed_dev_data.sql \
       src/main/resources/db/seed/V1000__seed_dev_data.sql
```
Ensure `application.yml` prod profile sets `spring.flyway.locations: classpath:db/migration` only. Dev/test profiles add `classpath:db/seed`.

Also remove the unconditional `INSERT INTO legal_entities` block from `V3__legal_entity_attribution.sql`.

**Effort:** S

---

### F-003 — IDOR: Visit Creation Does Not Verify Pet Ownership (CWE-639)

**File:** `src/main/java/com/petclinic/api/controller/VisitController.java`, line 55

`processNewVisitForm` accepts `ownerId` and `petId` as path variables but only passes `petId` to `VisitService.recordVisit`. A user can record a visit against any pet by changing the `petId` in the URL.

**Remediation:**
```java
// In VisitController.processNewVisitForm, before calling visitService:
Owner owner = ownerService.findById(ownerId);
owner.getPets().stream()
    .filter(p -> p.getId().equals(petId))
    .findFirst()
    .orElseThrow(() -> new ResponseStatusException(
        HttpStatus.NOT_FOUND, "Pet not found for owner"));
```

**Effort:** S

---

### F-004 — Client-Bindable `legalEntityId` Allows Arbitrary M&A Attribution (CWE-915)

**Files:** `VisitCommand.java`, `OwnerCommand.java`

`legalEntityId` is bound directly from form/JSON input and applied without existence or status checks. A STAFF user can attribute any owner or visit to any legal entity, corrupting M&A financial reconciliation.

**Remediation:**
- Add `@InitBinder` to `OwnerController` and `VisitController` to disallow `legalEntityId` for STAFF users.
- In service methods that accept `legalEntityId`, add `@PreAuthorize("hasRole('ROLE_MANAGEMENT')")` and validate that the target `LegalEntity` exists and `status != RETIRED`.

**Effort:** M

---

### F-005 — Wildcard Resource ARNs in IAM Policies (CWE-269)

**File:** `platform_artifacts/security_posture.iam_policies`

KMS and Cognito admin actions are granted on `arn:aws:kms:us-east-1:*:key/*` and `arn:aws:cognito-idp:us-east-1:*:userpool/*`. A compromised role could operate on any KMS key or Cognito user pool in the account.

**Remediation:** Scope each KMS statement to the specific CMK ARN. Scope Cognito admin actions to `aws_cognito_user_pool.petclinic.arn`.

**Effort:** S

## Low Findings (Summary)

| ID | Title | Effort |
|---|---|---|
| F-006 | Database master password stored in Terraform state | M |
| F-007 | Manual JSON construction with incomplete escaping (TD-005) | S |
| F-008 | REST endpoints return JPA entities directly; no pagination | S |
| F-009 | Database tier security groups allow unrestricted egress | S |
| F-010 | CloudWatch audit/application log groups not encrypted with CMK | S |
| F-011 | EKS node groups do not enforce IMDSv2 or hop limit of 1 | S |
| F-012 | S3 buckets lack a TLS-only bucket policy | S |

For F-006, use `manage_master_user_password = true` on `aws_db_instance` so RDS manages and rotates the secret automatically.
