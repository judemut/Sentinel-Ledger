import logging
from contextlib import asynccontextmanager
from typing import AsyncGenerator

from fastapi import FastAPI, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse

from models.schemas import ScoringRequest, ScoringResponse
from services.gemini_scorer import score_transaction

logging.basicConfig(
    level=logging.INFO,
    format="%(asctime)s %(levelname)s %(name)s %(message)s",
)

logger = logging.getLogger(__name__)


@asynccontextmanager
async def lifespan(app: FastAPI) -> AsyncGenerator[None, None]:
    logger.info("Fraud scoring engine starting")
    yield
    logger.info("Fraud scoring engine stopping")


app = FastAPI(
    title="Sentinel Ledger Fraud Scoring Engine",
    version="1.0.0",
    lifespan=lifespan,
)


@app.exception_handler(RequestValidationError)
async def validation_exception_handler(
    request: Request, exc: RequestValidationError
) -> JSONResponse:
    return JSONResponse(
        status_code=422,
        content={
            "status": 422,
            "error": "Validation Error",
            "detail": exc.errors(),
        },
    )


@app.exception_handler(Exception)
async def unhandled_exception_handler(
    request: Request, exc: Exception
) -> JSONResponse:
    logger.error(
        "Unhandled exception on %s %s: %s",
        request.method,
        request.url.path,
        type(exc).__name__,
    )
    return JSONResponse(
        status_code=500,
        content={
            "status": 500,
            "error": "Internal Server Error",
            "message": "An unexpected error occurred.",
        },
    )


@app.post("/score", response_model=ScoringResponse)
async def score(request: ScoringRequest) -> ScoringResponse:
    """Score a transaction for fraud risk.

    Validates the request against ScoringRequest schema before calling Gemini.
    Always returns a ScoringResponse — defaults to risk_score=0.5 on any
    upstream failure so the banking core is never blocked.
    """
    return await score_transaction(request)


@app.get("/health")
async def health() -> dict:
    """Liveness probe used by Docker Compose health check."""
    return {"status": "UP"}
