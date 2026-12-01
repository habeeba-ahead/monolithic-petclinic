---
title: "Observability & Monitoring"
description: "Metrics, logging, tracing, and alerting configuration for the PetClinic M&A platform."
section: "08-operations"
order: 2
tags:
  - "alerting"
  - "cloudwatch"
  - "correlation-id"
  - "fluent-bit"
  - "grafana"
  - "logging"
  - "mdc"
  - "metrics"
  - "micrometer"
  - "observability"
  - "opentelemetry"
  - "operations"
  - "prometheus"
  - "tracing"
related:
  - "08-operations/index.md"
  - "08-operations/runbook.md"
  - "06-integrations/sns-outbox.md"
trace_id: "meta-20261201-170803-fea95a9f"
diagram_types:
  - "flowchart"
last_validated: "2026-12-01"
---

# Observability & Monitoring

The platform uses three observability pillars: structured JSON logs (CloudWatch / Fluent Bit), Micrometer metrics (Prometheus), and distributed traces (OpenTelemetry). All three are correlated by a `correlationId` propagated through SLF4J MDC.

## Observability Stack

```mermaid
flowchart LR
    subgraph App["Spring Boot App"]
        MDC["SLF4J MDC\n(correlationId, traceId, spanId)"]
        Micrometer["Micrometer\nCounters / Timers"]
        OTEL["OpenTelemetry\nAgent"]
    end

    subgraph Collection
        FluentBit["Fluent Bit\n(DaemonSet)"]
        Prometheus["Prometheus\n(scrape :9090/actuator/prometheus)"]
        OTELCollector["OTEL Collector"]
    end

    subgraph Storage
        CW["CloudWatch Logs"]
        Grafana["Grafana / Managed Prometheus"]
        Tempo["Tempo / X-Ray"]
    end

    MDC --> FluentBit --> CW
    Micrometer --> Prometheus --> Grafana
    OTEL --> OTELCollector --> Tempo
```

## Structured Logging

All log output is JSON-structured. Each log line includes:

| Field | Source | Description |
|---|---|---|
| `timestamp` | Logback | ISO-8601 UTC |
| `level` | Logback | `INFO`, `WARN`, `ERROR` |
| `logger` | Logback | Fully-qualified class name |
| `message` | Application | Log message |
| `traceId` | OTEL / MDC | Distributed trace ID |
| `spanId` | OTEL / MDC | Current span ID |
| `correlationId` | MDC | Business correlation ID (UUID per request) |
| `service` | `application.yml` | `petclinic` |

Services extract `correlationId` from MDC at the start of each operation (falling back to a new UUID) and include it in audit events and outbox payloads, enabling end-to-end tracing from HTTP request through to SNS event.

## Metrics

Metrics are exposed at `/actuator/prometheus` on port 9090 (internal only). Key custom metrics:

| Metric | Type | Description |
|---|---|---|
| `outbox.events.published` | Counter | Outbox events successfully published to SNS |
| `outbox.events.failed` | Counter | Outbox publish attempts that failed (will retry) |
| `outbox.events.dead_letter` | Counter | Outbox events promoted to dead-letter after max retries |

These counters are registered by `OutboxRelayService` via `MeterRegistry` at construction time. A rising `outbox.events.dead_letter` rate indicates a persistent SNS connectivity or payload problem.

Standard Spring Boot Actuator metrics are also available: JVM memory, GC, HikariCP pool utilisation, HTTP request latency, and Tomcat thread pool.

## Distributed Tracing

OpenTelemetry is configured via `application.yml`:

```yaml
management:
  tracing:
    sampling:
      probability: 1.0   # 100% in dev; reduce in prod
otel:
  exporter:
    otlp:
      endpoint: ${OTEL_EXPORTER_OTLP_ENDPOINT}
  resource:
    attributes: service.name=petclinic
```

Trace IDs are automatically injected into MDC by the Spring Boot OTEL integration, so every log line carries the trace ID for correlation with the tracing backend.

## Actuator Endpoints

| Endpoint | Port | Auth Required | Purpose |
|---|---|---|---|
| `/actuator/health/liveness` | 9090 | No | Kubernetes liveness probe |
| `/actuator/health/readiness` | 9090 | No | Kubernetes readiness probe |
| `/actuator/prometheus` | 9090 | No (NetworkPolicy) | Prometheus scrape |
| `/actuator/metrics` | 9090 | No (NetworkPolicy) | JSON metrics browser |
| `/actuator/info` | 9090 | No (NetworkPolicy) | Build and version info |

All actuator endpoints are isolated on port 9090 and protected by Kubernetes NetworkPolicy, preventing external access (DEC-010).

## Alerting Recommendations

| Alert | Condition | Severity |
|---|---|---|
| Outbox dead-letter spike | `outbox.events.dead_letter` rate > 0 for 5 min | Critical |
| High outbox lag | `outbox.events.published` rate drops to 0 for > 30 s | Warning |
| HikariCP pool exhaustion | `hikaricp.connections.pending` > 0 for 2 min | Warning |
| Pod OOMKilled | Kubernetes event `OOMKilled` | Critical |
| Readiness probe failures | Kubernetes readiness probe failure rate > 0 | Warning |
