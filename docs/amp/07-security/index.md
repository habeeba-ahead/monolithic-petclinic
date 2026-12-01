---
title: "Security Overview"
description: "Authentication, authorization, CSRF protection, security filter chains, and the overall security posture of the PetClinic M&A platform."
section: "07-security"
order: 1
tags:
  - "authentication"
  - "authorization"
  - "cognito"
  - "csp"
  - "csrf"
  - "filter-chain"
  - "flowchart"
  - "hsts"
  - "irsa"
  - "oidc"
  - "rbac"
  - "secrets-management"
  - "security"
  - "spring-security"
related:
  - "07-security/findings.md"
  - "07-security/audit-trail.md"
  - "02-architecture/index.md"
  - "06-integrations/cognito-oidc.md"
  - "08-operations/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
scan_id: "SCAN-7F3A9C21"
risk_score: 17
risk_threshold: 18
adr_references:
  - "DEC-009"
  - "DEC-010"
---

# Security Overview

The PetClinic M&A platform uses Spring Security 6 (via Spring Boot 3) with AWS Cognito as the external OIDC identity provider. All application endpoints require authentication. Role-based access control (RBAC) is enforced at both the HTTP layer and the service method layer via `@PreAuthorize` annotations.

See [Architecture Overview](../02-architecture/index.md) for the broader system context.

## Authentication Flow

```mermaid
flowchart TD
    Request["Incoming HTTP Request"]

    Request --> FC1{"Matches /actuator/**?"}

    FC1 -- Yes --> ActuatorChain["Actuator Filter Chain\n(Order 1)"]
    ActuatorChain --> HealthCheck{"liveness or readiness?"}
    HealthCheck -- Yes --> PermitAll["200 OK"]
    HealthCheck -- No --> DenyAll["403 Denied"]

    FC1 -- No --> AppChain["Application Filter Chain\n(Order 2)"]
    AppChain --> PublicPath{"Public path?\n/ /welcome /css /js"}
    PublicPath -- Yes --> ServePublic["Serve without auth"]
    PublicPath -- No --> OIDCCheck{"Authenticated?"}

    OIDCCheck -- No --> CognitoRedirect["Redirect to AWS Cognito"]
    CognitoRedirect --> CognitoLogin["User logs in (Cognito Hosted UI)"]
    CognitoLogin --> IDToken["ID Token returned\n(cognito:groups claim)"]
    IDToken --> RoleMapping["OidcUserService\nmaps groups → ROLE_*"]
    RoleMapping --> OIDCCheck

    OIDCCheck -- Yes --> RoleCheck{"Role check"}
    RoleCheck -- "/management/**\nneeds ROLE_MANAGEMENT" --> ManagementCtrl["ManagementController"]
    RoleCheck -- "/api/v1/**\nauthenticated" --> RestCtrl["REST Controllers"]
    RoleCheck -- "other authenticated" --> WebCtrl["Web Controllers"]

    ManagementCtrl --> PreAuthorize["@PreAuthorize hasRole MANAGEMENT"]
    WebCtrl --> ServiceLayer["Service Layer (@PreAuthorize STAFF|MANAGEMENT)"]
    RestCtrl --> ServiceLayer
```

## Security Filter Chains

Two `SecurityFilterChain` beans are registered in `SecurityConfig`, ordered explicitly:

| Order | Chain | Matcher | Behaviour |
|---|---|---|---|
| 1 | `actuatorFilterChain` | `/actuator/**` | Permits `/actuator/health/liveness` and `/actuator/health/readiness` without authentication; denies all other actuator paths. |
| 2 | `applicationFilterChain` | All other paths | Permits static resources and `/`, `/welcome`; requires authentication for all other paths; enforces role checks on `/management/**`. |

The actuator chain is ordered first so that Kubernetes liveness and readiness probes are never blocked by the OAuth2 login redirect.

## AWS Cognito OIDC Integration

The application registers a single OIDC client named `cognito` in `application.yml`:

```yaml
spring:
  security:
    oauth2:
      client:
        registration:
          cognito:
            client-id: ${COGNITO_CLIENT_ID}
            client-secret: ${COGNITO_CLIENT_SECRET}
            scope: openid, profile, email
        provider:
          cognito:
            issuer-uri: ${COGNITO_ISSUER_URI}
```

All credentials are injected via environment variables — no secrets are stored in source control (DEC-009).

A custom `OidcUserService` bean in `SecurityConfig` reads the `cognito:groups` claim from the ID token and maps each group name to a Spring Security `ROLE_` authority:

- Cognito group `staff` → `ROLE_STAFF`
- Cognito group `management` → `ROLE_MANAGEMENT`

This externalises user management entirely to Cognito; the application maintains no local user store.

## Role-Based Access Control

| Role | Granted To | Permitted Operations |
|---|---|---|
| `ROLE_STAFF` | Clinic staff | Register/update owners, add/update pets, record visits, browse vet directory |
| `ROLE_MANAGEMENT` | Clinic management | All STAFF operations + revenue reports, migration run management, mapping specification approval |

Method-level security is enabled via `@EnableMethodSecurity` on `SecurityConfig`. Service methods use `@PreAuthorize` to enforce role requirements independently of the HTTP layer.

## CSRF Protection

CSRF protection uses `CookieCsrfTokenRepository` with `CsrfTokenRequestAttributeHandler`. The CSRF token is stored in a cookie and validated on all state-changing requests (POST, PUT, DELETE). REST API clients must read the `XSRF-TOKEN` cookie and include it in the `X-XSRF-TOKEN` request header.

## Security Headers

The application filter chain configures the following HTTP security headers:

- **Content Security Policy (CSP)**: Restricts script and style sources.
- **HSTS**: Enforces HTTPS with a long `max-age`.
- **Referrer Policy**: Set to `strict-origin-when-cross-origin`.
- **X-Frame-Options**: Denies framing to prevent clickjacking.

## Secrets Management

All secrets follow the environment variable injection pattern (DEC-009, GR-002):

- Database credentials: `DB_PRIMARY_URL`, `DB_PRIMARY_USERNAME`, `DB_PRIMARY_PASSWORD`
- OIDC client secret: `COGNITO_CLIENT_SECRET`
- SNS topic ARNs: `SNS_TOPIC_VISIT_CREATED`, `SNS_TOPIC_OWNER_UPDATED`, `SNS_TOPIC_PET_UPDATED`
- AWS credentials: resolved via IRSA (EKS Pod Identity) — no static AWS keys anywhere in the application.

## Known Security Findings

The security scan (SCAN-7F3A9C21) identified the following open items. None are blocking (risk score 17/18):

| ID | Severity | Summary |
|---|---|---|
| F-001 | Medium | Application uses RDS master credentials; a least-privilege `petclinic_app` role should be created. |
| F-003 | Medium | `VisitController` does not verify that the `petId` in the URL belongs to the `ownerId` (IDOR). |
| F-004 | Medium | `legalEntityId` is client-bindable in `VisitCommand` and `OwnerCommand`, allowing arbitrary M&A attribution by STAFF users. |
| F-005 | Medium | IAM policies grant KMS and Cognito admin actions on wildcard resource ARNs. |
| F-007 | Low | Manual JSON construction with incomplete escaping in outbox payloads (TD-005). |
| F-008 | Low | REST endpoints return JPA entities directly with no pagination on owner search. |

See [Security Findings Detail](./findings.md) for remediation guidance.
