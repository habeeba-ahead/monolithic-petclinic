---
title: "CI/CD Pipeline"
description: "CI/CD pipeline stages, build process, release management, and environment promotion for the PetClinic M&A platform."
section: "10-cicd"
order: 1
tags:
  - "approval-gate"
  - "build"
  - "cicd"
  - "codebuild"
  - "codepipeline"
  - "ecr"
  - "eks"
  - "image-tagging"
  - "pipeline"
  - "release"
  - "rolling-update"
  - "sast"
  - "sca"
  - "security-scan"
related:
  - "10-cicd/environments.md"
  - "07-security/findings.md"
  - "08-operations/runbook.md"
  - "09-testing/index.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
scan_id: "SCAN-7F3A9C21"
risk_score: 17
risk_threshold: 18
---

# CI/CD Pipeline

The PetClinic M&A platform uses AWS CodePipeline with AWS CodeBuild for continuous integration and delivery to Amazon EKS. Container images are stored in Amazon ECR. Deployments use a rolling update strategy with Kubernetes readiness probes as the gate.

## Pipeline Overview

```mermaid
flowchart LR
    subgraph Source
        Git["Git Push\n(main branch)"]
    end

    subgraph CI["CodeBuild – CI"]
        Compile["mvn compile"]
        Test["mvn test"]
        SecurityScan["Security Scan\n(SAST / SCA / Secrets)"]
        DockerBuild["docker build"]
        ImageScan["ECR Image Scan"]
        Push["docker push → ECR"]
    end

    subgraph CD_Staging["Deploy – Staging"]
        DeployStaging["kubectl apply\n(staging namespace)"]
        SmokeTest["Smoke Tests"]
    end

    subgraph CD_Prod["Deploy – Production"]
        ApprovalGate["Manual Approval"]
        DeployProd["kubectl apply\n(prod namespace)"]
        RolloutWatch["kubectl rollout status"]
    end

    Git --> Compile --> Test --> SecurityScan --> DockerBuild --> ImageScan --> Push
    Push --> DeployStaging --> SmokeTest
    SmokeTest --> ApprovalGate --> DeployProd --> RolloutWatch
```

## Pipeline Stages

### 1. Source

A push to the `main` branch triggers the pipeline. Feature branches run the CI stages only (no deployment).

### 2. Build & Test (CodeBuild)

```bash
# CodeBuild buildspec equivalent
mvn clean verify -Dspring.profiles.active=test
```

- Compiles the application with Java 21.
- Runs all unit and integration tests (Testcontainers spins up PostgreSQL).
- Fails the pipeline if any test fails.

### 3. Security Scan

The security scan stage runs SAST, SCA, secrets detection, IaC, IAM, and OWASP checks. The gate configuration:

- **Blocking severities:** `critical`, `high`
- **Risk threshold:** 18 (weighted score)
- **Current score:** 17 (gate passes)

The pipeline will fail if any `critical` or `high` finding is introduced, or if the weighted risk score exceeds 18. See [Security Findings](../07-security/findings.md) for the current open items.

### 4. Container Build & Push

```dockerfile
# Recommended multi-stage Dockerfile
FROM eclipse-temurin:21-jdk-alpine AS build
WORKDIR /app
COPY . .
RUN mvn package -DskipTests

FROM eclipse-temurin:21-jre-alpine
WORKDIR /app
COPY --from=build /app/target/*.jar app.jar
EXPOSE 8080 9090
ENTRYPOINT ["java", "-jar", "app.jar"]
```

Images are tagged with the Git commit SHA and pushed to ECR. ECR image scanning runs automatically on push. Immutable image tags are enforced on the ECR repository.

### 5. Deploy to Staging

The staging deployment uses `kubectl set image` or a Helm upgrade against the `petclinic-staging` namespace. Flyway migrations run automatically on pod startup. Smoke tests verify:

- `/actuator/health/readiness` returns `200 UP`
- `/actuator/health/liveness` returns `200 UP`
- A basic authenticated request to `/owners` returns `200`

### 6. Manual Approval Gate

A manual approval step in CodePipeline requires a designated approver to review the staging deployment before production promotion. This gate should be skipped only for hotfix deployments with explicit change management approval.

### 7. Deploy to Production

Production deployment uses a rolling update strategy:

```yaml
strategy:
  type: RollingUpdate
  rollingUpdate:
    maxSurge: 1
    maxUnavailable: 0
```

New pods must pass the readiness probe before old pods are terminated. The pipeline monitors `kubectl rollout status` and fails (triggering an alert) if the rollout does not complete within the timeout.

## Environment Promotion

| Environment | Trigger | Approval | Flyway Seed Data |
|---|---|---|---|
| `dev` | Feature branch push | None | Yes (`db/seed`) |
| `staging` | `main` branch push | None | No |
| `production` | Staging smoke tests pass | Manual | No |

## Image Tagging Strategy

| Tag | Format | Usage |
|---|---|---|
| Commit SHA | `sha-<7-char-git-sha>` | Immutable; used for all deployments |
| `latest` | `latest` | Convenience alias; never used in Kubernetes manifests |
| Semantic version | `v1.2.3` | Release tags; applied manually on release |

Kubernetes manifests always reference the commit SHA tag, never `latest`, to ensure deployments are reproducible and rollbacks are deterministic.

## Rollback

See [Operational Runbook](../08-operations/runbook.md#rollback-procedure) for rollback steps. The pipeline does not perform automatic rollback; on-call engineers must execute `kubectl rollout undo` manually after investigating the failure.
