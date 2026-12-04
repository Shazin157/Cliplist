import asyncio
import wave
from pathlib import Path
from typing import Optional

import httpx

from app.ai.prompt import (
    EXTRACTION_SYSTEM_PROMPT,
    FRAME_TRANSCRIPTION_PROMPT,
    build_user_prompt,
    parse_extraction_json,
)
from app.config import settings
from app.extractors.media import image_to_resized_jpeg_b64
from app.extractors.types import ExtractedContent
from app.schemas import ExtractionResult


_whisper_model = None
_rapid_ocr = None


async def list_ollama_models() -> tuple[bool, list[str]]:
    url = f"{settings.ollama_base_url.rstrip('/')}/api/tags"
    try:
        async with httpx.AsyncClient(timeout=4.0) as client:
            resp = await client.get(url)
            if resp.status_code != 200:
                return False, []
            data = resp.json()
            models = [m.get("name", "") for m in (data.get("models") or []) if m.get("name")]
            return True, models
    except Exception:
        return False, []


def _transcribe_with_faster_whisper(audio_path: Optional[Path]) -> str:
    """Local speech transcription using faster-whisper with wave+numpy decoding (avoids PyAV 3.14 issues)."""
    global _whisper_model
    if not audio_path or not Path(audio_path).exists():
        return ""
    try:
        from faster_whisper import WhisperModel  # type: ignore
        import numpy as np  # type: ignore

        with wave.open(str(audio_path), "rb") as wf:
            pcm = wf.readframes(wf.getnframes())
        if not pcm:
            return ""
        audio_arr = np.frombuffer(pcm, dtype=np.int16).astype(np.float32) / 32768.0

        if _whisper_model is None:
            _whisper_model = WhisperModel("tiny", device="cpu", compute_type="int8")
        segments, _ = _whisper_model.transcribe(audio_arr)
        return " ".join(seg.text.strip() for seg in segments if seg.text.strip())
    except Exception:
        return ""


def _ocr_frames_with_rapidocr(image_paths: list[Path]) -> str:
    """Extract on-screen text verbatim from sampled frames/screenshots using RapidOCR."""
    global _rapid_ocr
    valid_paths = [Path(p) for p in image_paths if Path(p).exists()][: settings.max_frames]
    if not valid_paths:
        return ""
    try:
        from rapidocr_onnxruntime import RapidOCR  # type: ignore

        if _rapid_ocr is None:
            _rapid_ocr = RapidOCR()

        sections: list[str] = []
        seen_blocks: set[str] = set()
        for idx, img_path in enumerate(valid_paths, start=1):
            res, _ = _rapid_ocr(str(img_path))
            lines = [str(r[1]).strip() for r in (res or []) if float(r[2]) > 0.55 and str(r[1]).strip()]
            if not lines:
                continue
            block = "\n".join(lines)
            norm_sig = " ".join(lines).lower()[:200]
            if norm_sig in seen_blocks:
                continue
            seen_blocks.add(norm_sig)
            sections.append(f"[Frame {idx}]\n{block}")
        return "\n\n".join(sections)
    except Exception:
        return ""


def _pick_local_model(available_models: list[str], has_images: bool) -> str:
    preferred = settings.ollama_model if has_images else settings.ollama_text_model
    if preferred in available_models:
        return preferred
    for m in available_models:
        if preferred.split(":")[0] in m:
            return m
    if settings.ollama_model in available_models:
        return settings.ollama_model
    if available_models:
        return available_models[0]
    return preferred


async def _describe_visuals_with_ollama(
    client: httpx.AsyncClient,
    vision_model: str,
    image_paths: list[Path],
) -> str:
    """Fallback vision pass when frames contain minimal OCR text (e.g. visual places/products)."""
    valid_paths = [Path(p) for p in image_paths if Path(p).exists()][:4]
    if not valid_paths:
        return ""
    url = f"{settings.ollama_base_url.rstrip('/')}/api/chat"
    notes: list[str] = []
    for idx, img_path in enumerate(valid_paths, start=1):
        b64, _ = image_to_resized_jpeg_b64(img_path, max_dim=896)
        payload = {
            "model": vision_model,
            "stream": False,
            "think": False,
            "options": {"temperature": 0.1, "num_ctx": 8192},
            "messages": [
                {
                    "role": "user",
                    "content": f"{FRAME_TRANSCRIPTION_PROMPT} Also note any places, objects, or products shown (Frame {idx}).",
                    "images": [b64],
                }
            ],
        }
        try:
            resp = await client.post(url, json=payload)
            if resp.status_code == 200:
                text = ((resp.json().get("message") or {}).get("content") or "").strip()
                if text:
                    notes.append(f"[Frame {idx}]\n{text}")
        except Exception:
            continue
    return "\n\n".join(notes)


async def extract_with_local_ollama(
    content: ExtractedContent,
    *,
    user_notes: str = "",
    source_url: str = "",
) -> tuple[ExtractionResult, str]:
    reachable, models = await list_ollama_models()
    if not reachable:
        raise RuntimeError(
            f"Local Ollama is not running at {settings.ollama_base_url}. "
            "Start Ollama or configure GEMINI_API_KEY in .env."
        )

    transcript = content.transcript
    if not transcript.strip() and content.audio_path:
        transcript = await asyncio.to_thread(_transcribe_with_faster_whisper, content.audio_path)
        if transcript:
            content.transcript = transcript

    valid_images = [Path(p) for p in content.image_paths if Path(p).exists()]
    visual_notes = await asyncio.to_thread(_ocr_frames_with_rapidocr, valid_images) if valid_images else ""

    async with httpx.AsyncClient(timeout=180.0) as client:
        # Only run slower multimodal vision model if RapidOCR found very little text on images
        if valid_images and len(visual_notes.strip()) < 40:
            vision_model = _pick_local_model(models, has_images=True)
            vision_desc = await _describe_visuals_with_ollama(client, vision_model, valid_images)
            if vision_desc:
                visual_notes = f"{visual_notes}\n\n{vision_desc}".strip()

        chosen_model = _pick_local_model(models, has_images=False)
        user_prompt = build_user_prompt(
            platform=content.platform,
            content_type=content.content_type,
            title=content.title,
            creator=content.creator,
            description=content.description,
            transcript=transcript,
            visual_notes=visual_notes,
            user_notes=user_notes,
        )

        payload = {
            "model": chosen_model,
            "stream": False,
            "think": False,
            "format": "json",
            "options": {"temperature": 0.1, "num_ctx": 16384},
            "messages": [
                {"role": "system", "content": EXTRACTION_SYSTEM_PROMPT},
                {"role": "user", "content": user_prompt},
            ],
        }

        url = f"{settings.ollama_base_url.rstrip('/')}/api/chat"
        resp = await client.post(url, json=payload)
        if resp.status_code != 200:
            raise RuntimeError(f"Ollama error {resp.status_code}: {resp.text[:400]}")
        data = resp.json()

    raw_json = (data.get("message") or {}).get("content") or ""
    if not raw_json.strip():
        raise RuntimeError("Ollama returned empty response")

    result = parse_extraction_json(
        raw_json,
        fallback_title=content.title,
        source_texts=(content.description, transcript, visual_notes, user_notes),
        source_url=source_url,
    )
    return result, f"ollama:{chosen_model}"
