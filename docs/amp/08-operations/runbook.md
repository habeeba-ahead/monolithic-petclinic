---
title: "Operational Runbook"
description: "Step-by-step procedures for common operational tasks: deployment, rollback, outbox dead-letter recovery, and database failover."
section: "08-operations"
order: 3
tags:
  - "caffeine"
  - "database"
  - "dead-letter"
  - "deployment"
  - "flowchart"
  - "hikaricp"
  - "kubectl"
  - "operations"
  - "outbox"
  - "rds-failover"
  - "rollback"
  - "runbook"
related:
  - "08-operations/index.md"
  - "08-operations/observability.md"
  - "10-cicd/index.md"
  - "06-integrations/sns-outbox.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
---

# Operational Runbook

This runbook covers the most common day-2 operational procedures for the PetClinic M&A platform.

## Deployment Procedure

```mermaid
flowchart TD
    Start["New image tag pushed to ECR"]
    Start --> Pipeline["CI/CD pipeline triggered"]
    Pipeline --> Build["Maven build + tests"]
    Build --> Scan["Container image scan"]
    Scan --> Deploy["kubectl set image / Helm upgrade"]
    Deploy --> Flyway["Flyway migrations run\n(application startup)"]
    Flyway --> Readiness["Readiness probe passes?"]
    Readiness -- Yes --> Done["Deployment complete"]
    Readiness -- No --> Rollback["kubectl rollout undo"]
    Rollback --> Alert["Alert on-call engineer"]
```

### Steps

1. Verify the new image tag is available in ECR.
2. Update the Kubernetes deployment image tag (via Helm values or `kubectl set image`).
3. Kubernetes performs a rolling update: new pods start, Flyway migrations run on startup, readiness probe must pass before old pods are terminated.
4. Monitor readiness probe status: `kubectl rollout status deployment/petclinic`.
5. If the rollout fails, roll back: `kubectl rollout undo deployment/petclinic`.

> **Note:** Flyway migrations run inside the application container on startup. If a migration fails, the application will not start and the pod will enter `CrashLoopBackOff`. Check pod logs for Flyway error output.

## Rollback Procedure

```bash
# Roll back to the previous deployment
kubectl rollout undo deployment/petclinic -n petclinic

# Verify rollback status
kubectl rollout status deployment/petclinic -n petclinic

# Check pod logs
kubectl logs -l app=petclinic -n petclinic --tail=100
```

> **Database note:** Flyway migrations are not automatically reversed on rollback. If the new version introduced a schema migration, the rolled-back application version must be compatible with the new schema. Design migrations to be backward-compatible (additive only).

## Outbox Dead-Letter Recovery

When `outbox.events.dead_letter` counter rises, events have failed to publish to SNS after the maximum retry attempts.

1. **Identify dead-letter events:**
   ```sql
   SELECT event_id, event_type, topic, attempts, created_at
   FROM outbox_events
   WHERE status = 'DEAD_LETTER'
   ORDER BY created_at DESC;
   ```

2. **Diagnose the root cause:** Check CloudWatch logs for `OutboxRelayService` errors. Common causes: SNS topic ARN misconfiguration, IAM permission denied, malformed JSON payload (F-007).

3. **Requeue for retry:** After fixing the root cause, reset the status:
   ```sql
   UPDATE outbox_events
   SET status = 'PENDING', attempts = 0
   WHERE status = 'DEAD_LETTER'
     AND event_type = '<affected_type>';
   ```
   The relay scheduler will pick up the events within 5 seconds.

## HikariCP Pool Exhaustion

If `hikaricp.connections.pending` is consistently above zero:

1. Check `APP_REPLICA_COUNT` environment variable — pool size is computed from this value.
2. Review slow query logs in RDS Performance Insights for long-running transactions holding connections.
3. Check for N+1 query patterns in recent code changes.
4. Temporarily increase pool size by adjusting `APP_REPLICA_COUNT` or the `spring.datasource.hikari.maximum-pool-size` override.

## Database Failover

RDS Multi-AZ failover is automatic. During failover (typically 60–120 seconds):

- HikariCP will exhaust its connection pool and begin rejecting requests.
- Spring Boot readiness probe will fail, removing the pod from the load balancer.
- After RDS promotes the replica, HikariCP will reconnect automatically.
- No application restart is required.

Monitor `hikaricp.connections.active` and `hikaricp.connections.pending` during failover events.

## Cache Warm-Up

After a fresh deployment, the Caffeine caches (`vets`, `petTypes`) are empty. The first request to each cached endpoint will hit the database. This is expected behaviour. Cache warm-up is automatic and completes within the first few requests.
