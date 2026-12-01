---
title: "AWS Cognito — OIDC Authentication Integration"
description: "How PetClinic integrates with AWS Cognito for OIDC authentication and Cognito group-to-Spring-role mapping."
section: "06-integrations"
order: 3
tags:
  - "authentication"
  - "aws"
  - "cognito"
  - "group-mapping"
  - "integrations"
  - "irsa"
  - "mfa"
  - "oauth2"
  - "oidc"
  - "security"
  - "sequenceDiagram"
  - "totp"
related:
  - "06-integrations/index.md"
  - "07-security/index.md"
  - "07-security/findings.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "sequenceDiagram"
last_validated: "2026-12-01"
adr_references:
  - "DEC-004"
security_finding_refs:
  - "F-005"
---

# AWS Cognito — OIDC Authentication Integration

PetClinic delegates all authentication to AWS Cognito via the OAuth2 Authorization Code flow with OIDC (DEC-004). Spring Security's `oauth2Login()` handles the redirect, token exchange, and session management. A custom `OidcUserService` maps Cognito group claims to Spring Security `ROLE_` authorities.

## OAuth2 Authorization Code Flow

```mermaid
sequenceDiagram
    actor User
    participant App as Spring Boot App
    participant Cognito as AWS Cognito

    User->>App: GET /owners (unauthenticated)
    App-->>User: 302 Redirect to Cognito Hosted UI
    User->>Cognito: Login (username + password / MFA)
    Cognito-->>User: Authorization Code
    User->>App: GET /login/oauth2/code/cognito?code=...
    App->>Cognito: POST /oauth2/token (exchange code)
    Cognito-->>App: ID Token + Access Token
    App->>App: OidcUserService extracts cognito:groups
    App->>App: Map groups to ROLE_STAFF / ROLE_MANAGEMENT
    App-->>User: 302 Redirect to original URL
    User->>App: GET /owners (authenticated)
    App-->>User: 200 OK
```

## Group-to-Role Mapping

The custom `OidcUserService` bean in `SecurityConfig` reads the `cognito:groups` claim from the OIDC ID token and maps each group name to a Spring Security `GrantedAuthority`:

```java
// Simplified from SecurityConfig.oidcUserService()
List<String> groups = idToken.getClaimAsStringList("cognito:groups");
Set<GrantedAuthority> authorities = groups.stream()
    .map(g -> new SimpleGrantedAuthority("ROLE_" + g.toUpperCase()))
    .collect(Collectors.toSet());
```

| Cognito Group | Spring Authority | Grants Access To |
|---|---|---|
| `staff` | `ROLE_STAFF` | Owner/pet/visit management, vet directory |
| `management` | `ROLE_MANAGEMENT` | Revenue reports, migration orchestration |

## Configuration

Cognito OIDC is configured in `application.yml` under `spring.security.oauth2.client`:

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
            redirect-uri: "{baseUrl}/login/oauth2/code/{registrationId}"
        provider:
          cognito:
            issuer-uri: https://cognito-idp.${AWS_REGION}.amazonaws.com/${COGNITO_USER_POOL_ID}
```

All sensitive values (`COGNITO_CLIENT_ID`, `COGNITO_CLIENT_SECRET`, `COGNITO_USER_POOL_ID`) are injected via environment variables. No credentials are stored in source control.

## Cognito MFA

Cognito is configured with MFA enabled for the `management` group. Staff users authenticate with username and password only. Management users are required to complete a TOTP or SMS MFA challenge before receiving the authorization code.

## Session Management

Spring Security manages the OIDC session server-side. The application is stateless at the HTTP request level (no server-side session affinity required for the business logic), but the Spring Security session cookie (`JSESSIONID`) must be routed to the same pod for the duration of the OAuth2 callback flow. In Kubernetes, this is handled by the ALB sticky session configuration during the login redirect.

## Related Security Findings

| Finding | Description |
|---|---|
| F-005 | Documented IAM policies grant Cognito admin actions (`AdminDeleteUser`, `AdminSetUserPassword`) on wildcard user pool resources. Should be scoped to the specific user pool ARN. |

See [Security](../07-security/index.md) for the full security posture.