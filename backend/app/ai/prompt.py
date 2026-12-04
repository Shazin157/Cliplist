import json
import re
from typing import Any
from urllib.parse import urlparse

from app.schemas import (
    CATEGORIES,
    ITEM_TYPES,
    ExtractedItemSchema,
    ExtractedLinkSchema,
    ExtractionResult,
)


EXTRACTION_SYSTEM_PROMPT = f"""You are an expert assistant that scans Instagram & YouTube videos, Reels, Shorts, carousels, and screenshots to extract EVERY idea, list item, and website/link for later use.

CRITICAL RULES:
1. READ EVERYTHING: Examine the caption, spoken transcript, AND every video frame / on-screen text carefully.
2. NEVER COLLAPSE LISTS: If the video shows or speaks a list (e.g. "01 Containerization, 02 Docker Architecture...", or "12 AWS services", or "5 places to visit"), you MUST extract EVERY individual item in that list as its own entry in "items". Do NOT summarize a 10-item list into 1 generic item.
3. GROUP SUB-LISTS: If the video shows multiple named lists/sections (e.g. "Master Docker", "Master AWS", "Master CI/CD"), set each item's "group_name" to its section heading. If there is a single list, set "group_name" to the list's title (or leave empty if not a list).
4. EXTRACT ALL LINKS & WEBSITES: Include every URL, website, domain, GitHub repo, or tool homepage shown on screen, spoken in the video, or in the caption inside "links" (and also on the matching item's "url" if it belongs to a specific item). Convert bare domains like "roadmap.sh" to "https://roadmap.sh".

Return ONLY a valid JSON object with this exact shape:
{{
  "title": "Concise descriptive title (max 80 chars)",
  "summary": "1-2 sentence overview of the video/post",
  "category": "EXACTLY ONE of: {", ".join(CATEGORIES)}",
  "is_list": true,
  "tags": ["2 to 5 short lowercase tags without #"],
  "links": [
    {{"label": "Site or Resource Name", "url": "https://example.com"}}
  ],
  "items": [
    {{
      "title": "Exact item or idea name",
      "details": "Useful context, explanation, or why it was mentioned",
      "item_type": "ONE of: {", ".join(ITEM_TYPES)}",
      "group_name": "Optional section/list heading",
      "url": "Optional direct URL if mentioned for this item"
    }}
  ]
}}
"""

FRAME_TRANSCRIPTION_PROMPT = """Carefully read ALL text visible inside these video frames / screenshots.
Transcribe verbatim:
- Every section heading or list title
- Every numbered or bulleted list item (keep the exact item names and numbers!)
- Every idea, tip, tool name, or recommendation shown on screen
- Every website, URL, domain name, or social/GitHub link visible on screen

Do NOT summarize or skip items. Output plain structured text grouped by what appears on screen."""

URL_FULL_RE = re.compile(r"https?://[^\s<>\"')\]}]+", re.IGNORECASE)
DOMAIN_RE = re.compile(
    r"\b([a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.(?:com|io|dev|sh|org|ai|app|net|co|xyz|me)(?:/[^\s<>\"')\]}]*)?)\b",
    re.IGNORECASE,
)


def build_user_prompt(
    *,
    platform: str,
    content_type: str,
    title: str,
    creator: str,
    description: str,
    transcript: str,
    visual_notes: str = "",
    user_notes: str = "",
) -> str:
    parts = [f"Platform: {platform} ({content_type})"]
    if creator:
        parts.append(f"Creator: {creator}")
    if title:
        parts.append(f"Original Title: {title}")
    if user_notes:
        parts.append(f"User's Note when saving: {user_notes}")
    if description:
        parts.append(f"Caption / Description:\n{description[:6000]}")
    if transcript:
        parts.append(f"Spoken Audio Transcript:\n{transcript[:12000]}")
    if visual_notes:
        parts.append(f"Text & Lists Read From Video Frames:\n{visual_notes[:16000]}")
    if not description and not transcript and not visual_notes:
        parts.append("No text caption or transcript was available; rely closely on the attached frames/screenshots/audio.")
    return "\n\n".join(parts)


def _normalize_extracted_url(raw: str) -> str:
    cleaned = raw.strip().rstrip(".,;:!?)]}\"'")
    if not cleaned:
        return ""
    if not cleaned.lower().startswith(("http://", "https://")):
        cleaned = f"https://{cleaned}"
    parsed = urlparse(cleaned)
    if not parsed.netloc or "." not in parsed.netloc:
        return ""
    return cleaned


def extract_links_from_text(*texts: str, exclude_url: str = "") -> list[ExtractedLinkSchema]:
    """Deterministically pull any URLs or domains found in captions/transcripts/frames."""
    excluded_norm = exclude_url.strip().rstrip("/").lower()
    found: list[ExtractedLinkSchema] = []
    seen: set[str] = set()

    combined = "\n".join(t for t in texts if t)
    for match in URL_FULL_RE.findall(combined):
        u = _normalize_extracted_url(match)
        if not u:
            continue
        key = u.rstrip("/").lower()
        if key == excluded_norm or key in seen:
            continue
        seen.add(key)
        host = urlparse(u).netloc.removeprefix("www.")
        found.append(ExtractedLinkSchema(label=host, url=u))

    for match in DOMAIN_RE.findall(combined):
        # Skip email-like or file extensions false positives
        if match.lower().endswith((".mp4", ".jpg", ".png", ".webp", ".py", ".js")):
            continue
        u = _normalize_extracted_url(match)
        if not u:
            continue
        key = u.rstrip("/").lower()
        # Avoid adding bare domain if a deeper URL on that host was already captured
        if key == excluded_norm or key in seen:
            continue
        if any(key in s for s in seen):
            continue
        seen.add(key)
        host = urlparse(u).netloc.removeprefix("www.")
        found.append(ExtractedLinkSchema(label=host, url=u))

    return found


def _match_category(raw: str) -> str:
    if not raw:
        return "Other"
    low = raw.strip().lower()
    for cat in CATEGORIES:
        if cat.lower() == low:
            return cat
    for cat in CATEGORIES:
        if any(word in low for word in cat.lower().replace("&", "").split()):
            return cat
    return "Other"


def _match_item_type(raw: str) -> str:
    low = (raw or "").strip().lower()
    if low in ITEM_TYPES:
        return low
    mapping = {
        "restaurant": "place",
        "cafe": "place",
        "location": "place",
        "travel": "place",
        "app": "tool",
        "software": "tool",
        "website": "tool",
        "ai": "tool",
        "ingredient": "recipe",
        "food": "recipe",
        "movie": "book",
        "show": "book",
        "podcast": "book",
        "article": "book",
        "step": "tip",
        "advice": "tip",
        "concept": "idea",
        "service": "tool",
    }
    return mapping.get(low, "idea")


def parse_extraction_json(
    raw_text: str,
    *,
    fallback_title: str = "",
    source_texts: tuple[str, ...] = (),
    source_url: str = "",
) -> ExtractionResult:
    cleaned = raw_text.strip()
    fence = re.search(r"```(?:json)?\s*([\s\S]*?)\s*```", cleaned, re.IGNORECASE)
    if fence:
        cleaned = fence.group(1).strip()

    if not cleaned.startswith("{"):
        start = cleaned.find("{")
        end = cleaned.rfind("}")
        if start != -1 and end > start:
            cleaned = cleaned[start : end + 1]

    data: dict[str, Any] = json.loads(cleaned)

    raw_items = data.get("items") or []
    items: list[ExtractedItemSchema] = []
    seen_item_keys: set[tuple[str, str]] = set()
    for entry in raw_items:
        if isinstance(entry, str):
            t = entry.strip()
            if t and ("", t.lower()) not in seen_item_keys:
                seen_item_keys.add(("", t.lower()))
                items.append(ExtractedItemSchema(title=t[:200], details="", item_type="idea"))
        elif isinstance(entry, dict):
            t = str(entry.get("title") or entry.get("name") or "").strip()
            d = str(entry.get("details") or entry.get("description") or "").strip()
            g = str(entry.get("group_name") or entry.get("group") or entry.get("section") or "").strip()
            u = _normalize_extracted_url(str(entry.get("url") or entry.get("link") or ""))
            it = _match_item_type(str(entry.get("item_type") or entry.get("type") or "idea"))
            key = (g.lower(), t.lower())
            if t and key not in seen_item_keys:
                seen_item_keys.add(key)
                items.append(
                    ExtractedItemSchema(
                        title=t[:200],
                        details=d[:1000],
                        item_type=it,
                        group_name=g[:120],
                        url=u[:2048],
                    )
                )

    # Merge LLM-extracted links with deterministic regex links from source text
    links: list[ExtractedLinkSchema] = []
    seen_urls: set[str] = set()
    excluded_norm = source_url.strip().rstrip("/").lower()

    for raw_link in data.get("links") or []:
        if isinstance(raw_link, str):
            u = _normalize_extracted_url(raw_link)
            label = urlparse(u).netloc.removeprefix("www.") if u else ""
        elif isinstance(raw_link, dict):
            u = _normalize_extracted_url(str(raw_link.get("url") or raw_link.get("link") or ""))
            label = str(raw_link.get("label") or raw_link.get("title") or raw_link.get("name") or "").strip()
            if not label and u:
                label = urlparse(u).netloc.removeprefix("www.")
        else:
            continue
        if u:
            ukey = u.rstrip("/").lower()
            if ukey != excluded_norm and ukey not in seen_urls:
                seen_urls.add(ukey)
                links.append(ExtractedLinkSchema(label=label[:200], url=u[:2048]))

    for item in items:
        if item.url:
            ukey = item.url.rstrip("/").lower()
            if ukey != excluded_norm and ukey not in seen_urls:
                seen_urls.add(ukey)
                links.append(ExtractedLinkSchema(label=item.title[:200], url=item.url))

    for auto_link in extract_links_from_text(*source_texts, exclude_url=source_url):
        ukey = auto_link.url.rstrip("/").lower()
        if ukey not in seen_urls:
            seen_urls.add(ukey)
            links.append(auto_link)

    raw_tags = data.get("tags") or []
    tags = [str(t).strip().lower().lstrip("#") for t in raw_tags if str(t).strip()][:6]

    is_list_raw = data.get("is_list")
    is_list = bool(is_list_raw) if is_list_raw is not None else len(items) >= 2

    return ExtractionResult(
        title=str(data.get("title") or fallback_title or "Saved Idea").strip()[:250],
        summary=str(data.get("summary") or "").strip()[:1500],
        category=_match_category(str(data.get("category") or "Other")),
        is_list=is_list,
        tags=tags,
        links=links,
        items=items,
    )
