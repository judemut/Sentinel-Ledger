from datetime import datetime
from decimal import Decimal
from typing import Annotated
from uuid import UUID

from pydantic import BaseModel, Field, field_validator


class ScoringRequest(BaseModel):
    transaction_id: UUID
    source_account_id: UUID
    target_account_id: UUID
    amount: Annotated[Decimal, Field(gt=Decimal("0"), max_digits=19, decimal_places=4)]
    currency: str
    initiated_at: datetime
    recent_transaction_count: Annotated[int, Field(ge=0)]

    @field_validator("currency")
    @classmethod
    def validate_currency(cls, v: str) -> str:
        """Enforce 3-letter ISO 4217 alphabetic code."""
        v = v.strip().upper()
        if len(v) != 3 or not v.isalpha():
            raise ValueError("currency must be a 3-letter ISO 4217 alphabetic code")
        return v


class ScoringResponse(BaseModel):
    transaction_id: UUID
    risk_score: Annotated[float, Field(ge=0.0, le=1.0)]
    reason: str
