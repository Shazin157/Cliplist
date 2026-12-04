import base64
from pathlib import Path
from typing import Optional

import httpx

from app.ai.prompt import EXTRACTION_SYSTEM_PROMPT, build_user_prompt, parse_extraction_json
from app.config import settings
from app.extractors.media import image_to_resized_jpeg_b64
from app.extractors.types import ExtractedContent
from app.schemas import ExtractionResult


GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta/models"


async def extract_with_gemini(
    content: ExtractedContent,
    *,
    user_notes: str = "",
    source_url: str = "",
    api_key: Optional[str] = None,
    model: Optional[str] = None,
) -> ExtractionResult:
    key = (api_key or settings.gemini_api_key).strip()
    if not key:
        raise RuntimeError("GEMINI_API_KEY is not configured")

    chosen_model = (model or settings.gemini_model).strip() or "gemini-2.5-flash"
    prompt_text = build_user_prompt(
        platform=content.platform,
        content_type=content.content_type,
        title=content.title,
        creator=content.creator,
        description=content.description,
        transcript=content.transcript,
        user_notes=user_notes,
    )

    parts: list[dict] = [{"text": prompt_text}]
    has_remote_video = False
    if content.remote_video_url.strip():
        parts.append({"fileData": {"fileUri": content.remote_video_url.strip()}})
        has_remote_video = True

    fallback_parts: list[dict] = [{"text": prompt_text}]
    for img_path in content.image_paths[: settings.max_frames]:
        if Path(img_path).exists():
            b64, mime = image_to_resized_jpeg_b64(Path(img_path), max_dim=1280)
            img_part = {"inlineData": {"mimeType": mime, "data": b64}}
            parts.append(img_part)
            fallback_parts.append(img_part)

    if (
        not content.transcript.strip()
        and content.audio_path
        and Path(content.audio_path).exists()
        and Path(content.audio_path).stat().st_size <= 10 * 1024 * 1024
    ):
        audio_b64 = base64.b64encode(Path(content.audio_path).read_bytes()).decode("ascii")
        audio_part = {"inlineData": {"mimeType": "audio/wav", "data": audio_b64}}
        parts.append(audio_part)
        fallback_parts.append(audio_part)

    def _build_payload(req_parts: list[dict]) -> dict:
        return {
            "systemInstruction": {"parts": [{"text": EXTRACTION_SYSTEM_PROMPT}]},
            "contents": [{"role": "user", "parts": req_parts}],
            "generationConfig": {
                "temperature": 0.15,
                "responseMimeType": "application/json",
            },
        }

    url = f"{GEMINI_API_BASE}/{chosen_model}:generateContent?key={key}"
    async with httpx.AsyncClient(timeout=90.0) as client:
        resp = await client.post(url, json=_build_payload(parts))
        if (
            resp.status_code != 200
            and has_remote_video
            and (
                content.title.strip()
                or content.description.strip()
                or content.transcript.strip()
                or len(fallback_parts) > 1
                or user_notes.strip()
            )
        ):
            # Retry without fileData if Gemini cannot access the YouTube URL directly (e.g. private/restricted)
            resp = await client.post(url, json=_build_payload(fallback_parts))
        if resp.status_code != 200:
            raise RuntimeError(f"Gemini API error {resp.status_code}: {resp.text[:400]}")
        data = resp.json()

    candidates = data.get("candidates") or []
    if not candidates:
        raise RuntimeError(f"Gemini returned no candidates: {data}")
    text_parts = [
        p.get("text", "")
        for p in (candidates[0].get("content", {}).get("parts") or [])
        if "text" in p
    ]
    raw_json = "\n".join(text_parts).strip()
    if not raw_json:
        raise RuntimeError("Gemini returned empty text response")

    return parse_extraction_json(
        raw_json,
        fallback_title=content.title,
        source_texts=(content.description, content.transcript, user_notes),
        source_url=source_url,
    )
