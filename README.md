# Sentinel Ledger

Sentinel Ledger is a high-concurrency core banking API that synchronously scores each transaction through an AI fraud detection layer before committing any balance change to the database. Built with Java 21, Spring Boot 3, PostgreSQL 16, FastAPI, and the Google Gemini API (free tier).

---

## Architecture

```mermaid
sequenceDiagram
    participant Client
    participant Core as banking-core (Spring Boot :8080)
    participant PG as PostgreSQL :5432
    participant Fraud as fraud-scoring-engine (FastAPI :8001)
    participant Gemini as Gemini API

    Client->>Core: POST /api/v1/transactions (HTTP Basic)
    Core->>PG: BEGIN SERIALIZABLE; SELECT account FOR UPDATE
    Core->>Fraud: POST /score {transaction metadata}
    Fraud->>Gemini: Structured prompt (temperature 0.1)
    Gemini-->>Fraud: {"risk_score": 0.n, "reason": "..."}
    Fraud-->>Core: ScoringResponse
    alt risk_score > 0.75
        Core->>PG: INSERT transaction (QUARANTINED); COMMIT
        Core-->>Client: 422 Transaction Quarantined
    else risk_score <= 0.75 or scoring unavailable
        Core->>PG: UPDATE balances; INSERT transaction (APPROVED); COMMIT
        Core-->>Client: 201 TransactionResponse
    end
```

---

## Prerequisites

- Docker and Docker Compose (Docker Desktop 4.x or later, or Docker Engine with Compose v2)
- A free Gemini API key — obtain one at [ai.google.dev](https://ai.google.dev)

No local Java or Python installation is required. All services run inside containers.

---

## Setup

```bash
cp .env.example .env
```

Open `.env` and set the following values:

| Variable | Description |
|---|---|
| `GEMINI_API_KEY` | Your Gemini API key from ai.google.dev |
| `POSTGRES_PASSWORD` | Postgres password (change before any network exposure) |
| `API_PASSWORD` | HTTP Basic password for the banking API |

Then start all services:

```bash
docker compose up --build
```

Flyway migrations run automatically on startup and create the schema. Two demo accounts are seeded.

The banking API is available at `http://localhost:8080`. The fraud engine is available at `http://localhost:8001/health`.

---

## Usage

The following demo accounts are seeded by `V2__seed.sql`:

| Account holder | UUID | Balance |
|---|---|---|
| Alice Thornton | `11111111-1111-1111-1111-111111111111` | £10,000.00 |
| Bob Hargreaves | `22222222-2222-2222-2222-222222222222` | £5,000.00 |

All transaction endpoints require HTTP Basic credentials (`API_USERNAME` / `API_PASSWORD` from `.env`). The examples below use the `.env.example` defaults.

### 1. Approved transaction

Submit a low-value transfer. The fraud engine returns a low risk score and the transaction is approved in a single database transaction.

```bash
curl -s -X POST http://localhost:8080/api/v1/transactions \
  -u demo:change_me_before_use \
  -H "Content-Type: application/json" \
  -d '{
    "sourceAccountId": "11111111-1111-1111-1111-111111111111",
    "targetAccountId": "22222222-2222-2222-2222-222222222222",
    "amount": "250.00",
    "currency": "GBP"
  }' | jq .
```

Expected response — HTTP 201:

```json
{
  "transactionId": "a3f9c121-4d2e-4b8f-9c1a-2f3e4d5b6c7a",
  "status": "APPROVED",
  "amount": 250.00,
  "currency": "GBP",
  "fraudScore": 0.0800,
  "fraudReason": "Normal transaction pattern consistent with account history.",
  "initiatedAt": "2025-05-24T14:22:00Z",
  "settledAt": "2025-05-24T14:22:00Z"
}
```

### 2. Quarantined transaction

Submit a large transfer that consumes nearly the entire account balance. The fraud engine returns a high risk score; the transaction is persisted as `QUARANTINED` and no balance change occurs.

```bash
curl -s -X POST http://localhost:8080/api/v1/transactions \
  -u demo:change_me_before_use \
  -H "Content-Type: application/json" \
  -d '{
    "sourceAccountId": "11111111-1111-1111-1111-111111111111",
    "targetAccountId": "22222222-2222-2222-2222-222222222222",
    "amount": "9500.00",
    "currency": "GBP"
  }' | jq .
```

Expected response — HTTP 422:

```json
{
  "timestamp": "2025-05-24T14:22:05Z",
  "status": 422,
  "error": "Transaction Quarantined",
  "message": "Transaction flagged for manual review due to elevated fraud risk.",
  "transactionId": "f47ac10b-58cc-4372-a567-0e02b2c3d479"
}
```

Note the `transactionId` in the response body — the transaction record exists in the database for audit purposes even though no funds moved.

### 3. Retrieve the quarantined transaction

Use the `transactionId` from the previous response to fetch the full transaction record.

```bash
TRANSACTION_ID="f47ac10b-58cc-4372-a567-0e02b2c3d479"   # replace with actual ID

curl -s "http://localhost:8080/api/v1/transactions/${TRANSACTION_ID}" \
  -u demo:change_me_before_use | jq .
```

Expected response — HTTP 200:

```json
{
  "transactionId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
  "status": "QUARANTINED",
  "amount": 9500.00,
  "currency": "GBP",
  "fraudScore": 0.8700,
  "fraudReason": "Transfer amount represents 95% of account balance — elevated risk of account takeover.",
  "initiatedAt": "2025-05-24T14:22:05Z",
  "settledAt": null
}
```

`settledAt` is `null` for quarantined transactions because no settlement occurred.

---

## Design Decisions

### SERIALIZABLE isolation

`TransactionService.processTransaction` runs under `Isolation.SERIALIZABLE`. This prevents phantom reads under high concurrency: without SERIALIZABLE isolation, two concurrent requests could both observe a sufficient balance before either debit commits, resulting in a double-spend. PostgreSQL will abort one conflicting transaction with SQLSTATE 40001; the service returns HTTP 503 and the caller retries. This is the correct behaviour for a financial ledger.

### Pessimistic locking

Even within a SERIALIZABLE transaction, two threads could both read the same balance row in a snapshot before either writes. `SELECT ... FOR UPDATE` on the source account row serialises access at the row level: the second thread blocks on the lock until the first commits, then reads the post-commit balance. The combination of SERIALIZABLE isolation and pessimistic locking eliminates the time-of-check/time-of-use window entirely.

### Fraud service failure is non-fatal

The fraud scoring engine calls an external AI API (Gemini). External services have availability SLAs below 100%. A 3-second timeout is enforced on the WebClient call; on any failure — timeout, connection refused, HTTP error — the client returns `null` and logs a WARN. The transaction proceeds as approved with a null `fraudScore`. The absence of a score is itself auditable and sufficient for a post-hoc review process. Halting transaction processing because a scoring service is unavailable is not an acceptable trade-off for a payment system.

---

## Production Considerations

The following changes are required before operating this system in a production environment:

- **Authentication**: Replace HTTP Basic Auth with OAuth 2.0 / JWT (Spring Security Resource Server). The in-memory single-user configuration is a demo convenience only.
- **Secrets management**: Move all credentials from `.env` files into HashiCorp Vault or AWS Secrets Manager. Containers should receive short-lived dynamic credentials injected at runtime, not static passwords committed to configuration.
- **Distributed tracing**: Instrument both services with OpenTelemetry and export spans to a collector (Jaeger, Grafana Tempo). Propagate trace IDs across the Spring Boot → FastAPI boundary via the `traceparent` header so a single transaction can be traced end-to-end through fraud scoring.
- **Rate limiting**: Apply per-account and per-IP transaction rate limits at the API gateway layer to defend against brute-force fraud and amplification attacks before requests reach the application.
- **Database exposure**: Remove the `ports` mapping for PostgreSQL in `docker-compose.yml`. The database must not be reachable outside the Docker network in any environment beyond local development.
- **Horizontal scaling**: The pessimistic locking and SERIALIZABLE isolation strategy are compatible with multiple application instances because the locking occurs at the database level. The fraud scoring engine is stateless and should be deployed behind a load balancer with at least two replicas to eliminate it as a single point of failure.

---

## Known Limitations

- The `gemini-2.0-flash-lite` model on the free tier is subject to per-minute request quotas. Under sustained load the fraud engine may receive 429 responses from Gemini, which are treated as scoring failures and result in the transaction being approved with a null fraud score.
- Authentication is HTTP Basic with a single hardcoded user. Multi-tenant authentication is out of scope for this portfolio demonstration.
- PostgreSQL is exposed on the host at port 5432 in the current `docker-compose.yml` for development convenience. This must be removed before any deployment beyond a local machine.
