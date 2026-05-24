# API Reference — Sentinel Ledger

## Overview

Base URL: `http://localhost:8080/api/v1`

All endpoints except `/health` require HTTP Basic authentication using the credentials
configured via `API_USERNAME` and `API_PASSWORD` in your `.env` file.

---

## Authentication

Pass credentials with every request using the `-u` flag:

```bash
-u demo:change_me_before_use
```

A missing or invalid credential returns HTTP 401 with no body.

---

## Error Envelope

All error responses use a consistent structure regardless of the error type.

```json
{
  "timestamp": "2025-05-24T14:22:01Z",
  "status": 422,
  "error": "Transaction Quarantined",
  "message": "Transaction flagged for manual review due to elevated fraud risk.",
  "transactionId": "f47ac10b-58cc-4372-a567-0e02b2c3d479"
}
```

| Field | Type | Description |
|---|---|---|
| `timestamp` | ISO 8601 string | UTC timestamp of the error |
| `status` | integer | HTTP status code |
| `error` | string | Short error category |
| `message` | string | Human-readable description |
| `transactionId` | UUID or null | Present only for `Transaction Quarantined` responses |

---

## Demo Accounts

The following accounts are seeded by `V2__seed.sql` for development use.

| Account holder | UUID | Balance |
|---|---|---|
| Alice Thornton | `11111111-1111-1111-1111-111111111111` | £10,000.00 |
| Bob Hargreaves | `22222222-2222-2222-2222-222222222222` | £5,000.00 |

---

## Endpoints

### POST /api/v1/transactions

Submit a transaction for processing. The service acquires a pessimistic lock on the source
account, calls the fraud scoring engine, and either approves or quarantines the transaction
within a single SERIALIZABLE database transaction.

**Request body**

| Field | Type | Constraints |
|---|---|---|
| `sourceAccountId` | UUID | Required. Must reference an existing account. |
| `targetAccountId` | UUID | Required. Must differ from `sourceAccountId`. |
| `amount` | decimal | Required. Must be positive. |
| `currency` | string | Required. Exactly 3 characters (ISO 4217). |

---

#### Example 1 — Approved transaction

A low-value transfer that clears fraud scoring and is settled immediately.

**Request**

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

**Response — HTTP 201 Created**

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

**Behaviour**

- Alice's balance decreases by £250.00; Bob's increases by £250.00.
- An audit record with event `APPROVED` is written to `transaction_audit`.
- `fraudScore` and `fraudReason` reflect the Gemini response. Exact values vary between calls.

---

#### Example 2 — Quarantined transaction

A large transfer flagged by the fraud engine as high-risk. The transaction record is persisted
with status `QUARANTINED` and no balance change occurs.

**Request**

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

**Response — HTTP 422 Unprocessable Entity**

```json
{
  "timestamp": "2025-05-24T14:22:05Z",
  "status": 422,
  "error": "Transaction Quarantined",
  "message": "Transaction flagged for manual review due to elevated fraud risk.",
  "transactionId": "f47ac10b-58cc-4372-a567-0e02b2c3d479"
}
```

**Behaviour**

- No funds move. Alice's balance is unchanged.
- The transaction row exists in the database with `status = 'QUARANTINED'` and the fraud score recorded.
- An audit record with event `QUARANTINED` and the fraud reason as detail is written.
- The `transactionId` in the response body can be used to retrieve the full transaction record.

---

### GET /api/v1/transactions/{id}

Retrieve a transaction by its UUID, regardless of status.

#### Example 3 — Retrieve the quarantined transaction

Use the `transactionId` returned in the Example 2 response body.

**Request**

```bash
TRANSACTION_ID="f47ac10b-58cc-4372-a567-0e02b2c3d479"   # replace with actual ID

curl -s "http://localhost:8080/api/v1/transactions/${TRANSACTION_ID}" \
  -u demo:change_me_before_use | jq .
```

**Response — HTTP 200 OK**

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

**Behaviour**

- `settledAt` is `null` for any transaction that did not settle (`QUARANTINED`, `FAILED`).
- Returns HTTP 404 if the ID does not match any transaction record.

---

### GET /api/v1/accounts/{id}/transactions

List all transactions associated with an account, ordered by `initiatedAt` descending.
Returns both sent and received transactions.

**Request**

```bash
curl -s "http://localhost:8080/api/v1/accounts/11111111-1111-1111-1111-111111111111/transactions" \
  -u demo:change_me_before_use | jq .
```

**Response — HTTP 200 OK**

```json
[
  {
    "transactionId": "f47ac10b-58cc-4372-a567-0e02b2c3d479",
    "status": "QUARANTINED",
    "amount": 9500.00,
    "currency": "GBP",
    "fraudScore": 0.8700,
    "fraudReason": "Transfer amount represents 95% of account balance — elevated risk of account takeover.",
    "initiatedAt": "2025-05-24T14:22:05Z",
    "settledAt": null
  },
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
]
```

**Behaviour**

- Returns an empty array `[]` if the account exists but has no transactions.
- Returns HTTP 404 if the account ID does not exist.

---

### GET /api/v1/health

Liveness check. Does not require authentication.

**Request**

```bash
curl -s http://localhost:8080/api/v1/health | jq .
```

**Response — HTTP 200 OK**

```json
{
  "status": "UP"
}
```

---

### GET /health (fraud engine)

Liveness check for the fraud scoring service directly.

**Request**

```bash
curl -s http://localhost:8001/health | jq .
```

**Response — HTTP 200 OK**

```json
{
  "status": "UP"
}
```

---

## Error Reference

| HTTP status | `error` value | Cause |
|---|---|---|
| 400 | `Validation Failed` | Request body fails Bean Validation (missing field, negative amount, invalid currency format) |
| 400 | `Malformed Request` | Request body cannot be parsed as JSON |
| 401 | — | Missing or invalid HTTP Basic credentials |
| 404 | `Account Not Found` | `sourceAccountId` or `targetAccountId` does not reference an existing account |
| 404 | `Transaction Not Found` | No transaction exists for the given ID |
| 422 | `Insufficient Funds` | Source account balance is less than the requested amount |
| 422 | `Transaction Quarantined` | Fraud score returned by the engine exceeded the 0.75 threshold |
| 503 | `Serialization Conflict` | Concurrent SERIALIZABLE transaction conflict — safe to retry immediately |
| 500 | `Internal Server Error` | Unexpected server-side failure |
