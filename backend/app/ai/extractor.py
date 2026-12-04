from typing import Optional

from app.ai.gemini_client import extract_with_gemini
from app.ai.local_client import extract_with_local_ollama
from app.config import settings
from app.extractors.types import ExtractedContent
from app.schemas import ExtractionResult


async def run_hybrid_extraction(
    content: ExtractedContent,
    *,
    user_notes: str = "",
    source_url: str = "",
    ai_mode_override: Optional[str] = None,
) -> tuple[ExtractionResult, str]:
    """
    Extract structured ideas using configured hybrid strategy:
    - 'hybrid': Try Gemini Free Tier if key is present; on missing key, error, or rate limit, fall back to local Ollama.
    - 'gemini': Gemini Free Tier only.
    - 'local': Local Ollama only.
    Returns (ExtractionResult, provider_label).
    """
    mode = (ai_mode_override or settings.ai_mode or "hybrid").lower()
    gemini_error: Optional[Exception] = None

    if mode in ("hybrid", "gemini") and settings.gemini_api_key.strip():
        try:
            res = await extract_with_gemini(
                content,
                user_notes=user_notes,
                source_url=source_url,
            )
            return res, f"gemini:{settings.gemini_model}"
        except Exception as exc:
            gemini_error = exc
            if mode == "gemini":
                raise

    if mode in ("hybrid", "local"):
        try:
            return await extract_with_local_ollama(
                content,
                user_notes=user_notes,
                source_url=source_url,
            )
        except Exception as local_exc:
            if gemini_error is not None:
                raise RuntimeError(
                    f"Gemini failed ({gemini_error}) and Local Ollama fallback failed ({local_exc})"
                ) from local_exc
            raise

    raise RuntimeError("No AI provider available. Set GEMINI_API_KEY or run Ollama locally.")
