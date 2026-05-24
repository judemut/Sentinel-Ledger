# Architecture

<!-- Placeholder: detailed architecture narrative to be completed after implementation. -->

## Component Overview

| Component             | Role                                                                 |
|-----------------------|----------------------------------------------------------------------|
| banking-core          | Spring Boot REST API, transaction orchestration, balance management  |
| fraud-scoring-engine  | FastAPI service, Gemini prompt construction, risk score return       |
| PostgreSQL 16         | Persistent store for accounts, transactions, and audit log           |

## Request Lifecycle

<!-- Placeholder: sequence diagram and prose explanation. -->

## Concurrency Model

<!-- Placeholder: explanation of SERIALIZABLE isolation and FOR UPDATE locking. -->

## Failure Modes

<!-- Placeholder: fraud engine timeout, database unavailability, Gemini quota exhaustion. -->
