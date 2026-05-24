import json
import logging
from uuid import UUID

import google.generativeai as genai

from config import GEMINI_API_KEY
from models.schemas import ScoringRequest, ScoringResponse

logger = logging.getLogger(__name__)

_DEFAULT_RISK_SCORE: float = 0.5
_DEFAULT_REASON: str = (
    "Scoring unavailable; conservative default applied for manual review."
)

SYSTEM_PROMPT = """
You are a fraud risk scoring engine for a core banking system.
You will receive transaction metadata and must respond ONLY with valid JSON.
No explanation, no markdown, no preamble.

Response format:
{
  "risk_score": <float between 0.0 and 1.0>,
  "reason": "<single concise sentence explaining the score>"
}

Scoring guidance:
- 0.0 to 0.3: Low risk. Normal transaction patterns.
- 0.3 to 0.6: Moderate risk. Unusual but plausible.
- 0.6 to 0.75: Elevated risk. Recommend review.
- 0.75 to 1.0: High risk. Likely fraudulent. Quarantine.

Consider: unusually large amounts, high transaction frequency from the same account,
transfers outside normal business hours, round-number amounts in excess of thresholds,
repeated transfers to the same target account in short succession.
"""

genai.configure(api_key=GEMINI_API_KEY)

_model = genai.GenerativeModel(
    model_name="gemini-2.0-flash-lite",
    system_instruction=SYSTEM_PROMPT,
    generation_config=genai.GenerationConfig(
        temperature=0.1,
        response_mime_type="application/json",
    ),
)


def _build_prompt(request: ScoringRequest) -> str:
    """Construct the structured user prompt from transaction metadata."""
    return (
        f"Transaction ID: {request.transaction_id}\n"
        f"Source account: {request.source_account_id}\n"
        f"Target account: {request.target_account_id}\n"
        f"Amount: {request.amount} {request.currency}\n"
        f"Initiated at: {request.initiated_at.isoformat()}\n"
        f"Recent transactions from source account (last 10 min): "
        f"{request.recent_transaction_count}"
    )


def _parse_response(transaction_id: UUID, text: str) -> ScoringResponse:
    """Parse and validate the Gemini JSON response.

    Raises ValueError or KeyError on any schema violation so the caller
    can substitute the safe default.
    """
    data = json.loads(text)
    risk_score = float(data["risk_score"])
    reason = str(data["reason"]).strip()

    if not (0.0 <= risk_score <= 1.0):
        raise ValueError(f"risk_score {risk_score!r} is outside [0.0, 1.0]")
    if not reason:
        raise ValueError("reason field is empty")

    return ScoringResponse(
        transaction_id=transaction_id,
        risk_score=risk_score,
        reason=reason,
    )


def _default_response(transaction_id: UUID) -> ScoringResponse:
    return ScoringResponse(
        transaction_id=transaction_id,
        risk_score=_DEFAULT_RISK_SCORE,
        reason=_DEFAULT_REASON,
    )


async def score_transaction(request: ScoringRequest) -> ScoringResponse:
    """Score a transaction for fraud risk using the Gemini API.

    Returns a default score of 0.5 on any API failure or malformed response.
    The caller is guaranteed a valid ScoringResponse regardless of outcome.
    """
    prompt = _build_prompt(request)
    try:
        response = await _model.generate_content_async(prompt)
        return _parse_response(request.transaction_id, response.text)
    except (json.JSONDecodeError, KeyError, ValueError) as exc:
        logger.warning(
            "Malformed Gemini response for transaction %s: %s",
            request.transaction_id,
            exc,
        )
        return _default_response(request.transaction_id)
    except Exception as exc:
        logger.warning(
            "Gemini API call failed for transaction %s: %s",
            request.transaction_id,
            type(exc).__name__,
        )
        return _default_response(request.transaction_id)
