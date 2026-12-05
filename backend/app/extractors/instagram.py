import base64
import html
import json
import os
import re
from pathlib import Path
from typing import Optional

import httpx
import yt_dlp

from app.config import settings
from app.extractors.media import extract_audio_wav, extract_key_frames, get_ffmpeg_exe
from app.extractors.types import ExtractedContent

_BROWSER_UA = (
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
    "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)
_EMBED_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
_PREVIEW_UA = "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"


def _resolve_instagram_cookiefile() -> Optional[str]:
    """Return path to cookies file from INSTAGRAM_COOKIES_FILE or INSTAGRAM_COOKIES_B64 if set."""
    if settings.instagram_cookies_file:
        cookie_path = Path(settings.instagram_cookies_file)
        if cookie_path.exists():
            return str(cookie_path)

    cookie_b64 = os.getenv("INSTAGRAM_COOKIES_B64", "").strip()
    if cookie_b64:
        try:
            decoded = base64.b64decode(cookie_b64)
            target = settings.data_dir / "instagram_cookies.txt"
            target.parent.mkdir(parents=True, exist_ok=True)
            if not target.exists() or target.read_bytes() != decoded:
                target.write_bytes(decoded)
            return str(target)
        except Exception:
            pass
    return None


def _extract_instagram_shortcode(url: str) -> str:
    m = re.search(r"instagram\.com/(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)", url, re.IGNORECASE)
    return m.group(1) if m else ""


def _decode_embedded_url(raw: str) -> str:
    cleaned = (
        raw.replace(r"\\/", "/")
        .replace(r"\/", "/")
        .replace(r"\\u0026", "&")
        .replace(r"\u0026", "&")
        .replace(r"\u0025", "%")
    )
    return html.unescape(cleaned).strip()


def _download_media_file(media_url: str, dest: Path, *, max_bytes: int = 40 * 1024 * 1024) -> bool:
    if not media_url:
        return False
    dest.parent.mkdir(parents=True, exist_ok=True)
    headers = {
        "User-Agent": _BROWSER_UA,
        "Referer": "https://www.instagram.com/",
    }
    try:
        with httpx.Client(timeout=20.0, follow_redirects=True, headers=headers) as client:
            resp = client.get(media_url)
            if resp.status_code == 200 and resp.content and len(resp.content) <= max_bytes:
                dest.write_bytes(resp.content)
                return True
    except Exception:
        pass
    return False


def _download_thumbnail(thumb_url: str, dest_dir: Path) -> str:
    dest = dest_dir / "thumb.jpg"
    if _download_media_file(thumb_url, dest, max_bytes=10 * 1024 * 1024):
        return str(dest.relative_to(settings.media_dir)).replace("\\", "/")
    return ""


def _extract_meta_tag(page_html: str, prop: str) -> str:
    patterns = (
        rf'<meta\b[^>]*\b(?:property|name)=["\']{re.escape(prop)}["\'][^>]*\bcontent="([^"]*)"',
        rf'<meta\b[^>]*\bcontent="([^"]*)"[^>]*\b(?:property|name)=["\']{re.escape(prop)}["\']',
        rf"<meta\b[^>]*\b(?:property|name)=[\"']{re.escape(prop)}[\"'][^>]*\bcontent='([^']*)'",
        rf"<meta\b[^>]*\bcontent='([^']*)'[^>]*\b(?:property|name)=[\"']{re.escape(prop)}[\"']",
    )
    for pat in patterns:
        m = re.search(pat, page_html, re.IGNORECASE)
        if m and m.group(1).strip():
            return html.unescape(m.group(1)).strip()
    return ""


def _fetch_og_fallback(url: str) -> tuple[str, str, str, str]:
    """Lightweight OpenGraph fallback returning (title, creator, caption, image_url)."""
    for ua in (_PREVIEW_UA, _BROWSER_UA):
        try:
            with httpx.Client(
                timeout=15.0,
                follow_redirects=True,
                headers={"User-Agent": ua, "Accept-Language": "en-US,en;q=0.9"},
            ) as client:
                resp = client.get(url)
                if resp.status_code != 200:
                    continue
                body = resp.text
                if "/accounts/login" in str(resp.url) and "og:description" not in body:
                    continue
                og_title = _extract_meta_tag(body, "og:title")
                og_desc = _extract_meta_tag(body, "og:description")
                og_img = _extract_meta_tag(body, "og:image")
                creator = ""
                if og_desc:
                    m_creator = re.match(
                        r'^[\d,.KMB]+\s+likes?,\s+[\d,.KMB]+\s+comments?\s+-\s+([^\s]+)\s+on\s+[^:]+:\s*"?(.*?)"?$',
                        og_desc,
                        re.DOTALL | re.IGNORECASE,
                    )
                    if m_creator:
                        creator = m_creator.group(1).strip().lstrip("@")
                        og_desc = m_creator.group(2).strip()
                if og_desc or og_title or og_img:
                    return og_title, creator, og_desc, og_img
        except Exception:
            continue
    return "", "", "", ""


def _parse_instagram_embed_html(body: str) -> dict:
    result = {
        "creator": "",
        "caption": "",
        "image_urls": [],
        "video_urls": [],
    }
    if not body:
        return result

    m_user = re.search(r'class=["\'][^"\']*UsernameText[^"\']*["\'][^>]*>([^<]+)<', body)
    if m_user:
        result["creator"] = html.unescape(m_user.group(1)).strip().lstrip("@")

    m_caption = re.search(r'<div[^>]+class=["\'][^"\']*Caption["\'][^>]*>(.*?)</div>', body, re.DOTALL)
    if m_caption:
        cap_html = re.sub(
            r'<a[^>]+class=["\'][^"\']*CaptionUsername[^"\']*["\'][^>]*>.*?</a>',
            "",
            m_caption.group(1),
            flags=re.DOTALL,
        )
        cap_html = re.sub(r"<br\s*/?>", "\n", cap_html, flags=re.IGNORECASE)
        cap_text = re.sub(r"<[^>]+>", " ", cap_html)
        cap_text = html.unescape(cap_text)
        lines = [re.sub(r"[ \t]+", " ", ln).strip() for ln in cap_text.splitlines()]
        result["caption"] = "\n".join(ln for ln in lines if ln).strip()

    norm = body.replace(r"\\/", "/").replace(r"\/", "/").replace(r"\"", '"')
    video_urls = [
        _decode_embedded_url(m)
        for m in re.findall(r'"video_url"\s*:\s*"(https?://[^"]+)"', norm)
    ]
    image_urls = [
        _decode_embedded_url(m)
        for m in re.findall(r'"display_url"\s*:\s*"(https?://[^"]+)"', norm)
    ]
    if not image_urls:
        image_urls = [
            html.unescape(m).strip()
            for m in re.findall(
                r'<img[^>]+class=["\'][^"\']*EmbeddedMediaImage[^"\']*["\'][^>]+src=["\']([^"\']+)["\']',
                body,
            )
        ]

    # Fall back to OpenGraph tags if client sent normal page HTML instead of embed HTML
    if not result["caption"]:
        og_desc = _extract_meta_tag(body, "og:description")
        if og_desc:
            m_creator = re.match(
                r'^[\d,.KMB]+\s+likes?,\s+[\d,.KMB]+\s+comments?\s+-\s+([^\s]+)\s+on\s+[^:]+:\s*"?(.*?)"?$',
                og_desc,
                re.DOTALL | re.IGNORECASE,
            )
            if m_creator:
                result["creator"] = result["creator"] or m_creator.group(1).strip().lstrip("@")
                result["caption"] = m_creator.group(2).strip()
            else:
                result["caption"] = og_desc
    if not image_urls:
        og_img = _extract_meta_tag(body, "og:image")
        if og_img:
            image_urls = [og_img]

    result["video_urls"] = list(dict.fromkeys(u for u in video_urls if u))
    result["image_urls"] = list(dict.fromkeys(u for u in image_urls if u))
    return result


def _fetch_embed_fallback(url: str, *, is_reel: bool) -> dict:
    """Fetch public Instagram embed HTML when yt-dlp hits HTTP 429 or login redirects."""
    shortcode = _extract_instagram_shortcode(url)
    if not shortcode:
        return {"creator": "", "caption": "", "image_urls": [], "video_urls": []}

    candidates = [
        f"https://www.instagram.com/p/{shortcode}/embed/captioned/",
        f"https://www.instagram.com/p/{shortcode}/embed/",
    ]
    if is_reel:
        candidates.insert(0, f"https://www.instagram.com/reel/{shortcode}/embed/captioned/")

    body = ""
    for ua in (_EMBED_UA, _PREVIEW_UA):
        headers = {"User-Agent": ua, "Accept-Language": "en-US,en;q=0.9"}
        with httpx.Client(timeout=15.0, follow_redirects=True, headers=headers) as client:
            for embed_url in candidates:
                try:
                    resp = client.get(embed_url)
                    if resp.status_code == 200 and (
                        'class="Caption"' in resp.text
                        or "EmbeddedMediaImage" in resp.text
                        or "display_url" in resp.text
                        or "video_url" in resp.text
                    ):
                        body = resp.text
                        break
                except Exception:
                    continue
        if body:
            break

    return _parse_instagram_embed_html(body)


def extract_instagram(url: str, source_id: int) -> ExtractedContent:
    is_reel = "/reel/" in url.lower() or "/reels/" in url.lower() or "/tv/" in url.lower()
    content_type = "reel" if is_reel else "post"
    work_dir = settings.media_dir / f"source_{source_id}"
    work_dir.mkdir(parents=True, exist_ok=True)

    ffmpeg_exe = get_ffmpeg_exe()
    ydl_opts: dict = {
        "quiet": True,
        "no_warnings": True,
        "outtmpl": str(work_dir / "ig_%(autonumber)s.%(ext)s"),
        "merge_output_format": "mp4",
    }
    if ffmpeg_exe:
        ydl_opts["ffmpeg_location"] = ffmpeg_exe
    cookiefile = _resolve_instagram_cookiefile()
    if cookiefile:
        ydl_opts["cookiefile"] = cookiefile

    title = ""
    creator = ""
    caption = ""
    thumb_rel = ""
    image_paths: list[Path] = []
    audio_path: Optional[Path] = None
    used_prefetched = False

    prefetched_path = work_dir / "prefetched.json"
    if prefetched_path.exists():
        try:
            pref = json.loads(prefetched_path.read_text(encoding="utf-8"))
            parsed_embed = _parse_instagram_embed_html(pref.get("embed_html") or "")
            creator = (pref.get("creator") or parsed_embed["creator"] or "").strip()
            caption = (pref.get("caption") or parsed_embed["caption"] or "").strip()
            title = (pref.get("title") or (f"{creator} on Instagram" if creator else "")).strip()

            for img_name in pref.get("image_files") or []:
                cand = work_dir / img_name
                if cand.is_file():
                    image_paths.append(cand)
                    if not thumb_rel:
                        thumb_rel = str(cand.relative_to(settings.media_dir)).replace("\\", "/")

            if len(parsed_embed["image_urls"]) > 1 or len(parsed_embed["video_urls"]) > 1 or len(image_paths) > 1:
                content_type = "carousel"

            # Best-effort download any missing slide images or reel video from CDN URLs
            if not image_paths and parsed_embed["image_urls"]:
                for idx, img_url in enumerate(parsed_embed["image_urls"][: settings.max_frames]):
                    dest = work_dir / f"ig_fb_{idx:02d}.jpg"
                    if _download_media_file(img_url, dest, max_bytes=12 * 1024 * 1024):
                        image_paths.append(dest)
                        if not thumb_rel:
                            thumb_rel = str(dest.relative_to(settings.media_dir)).replace("\\", "/")

            vid_urls = parsed_embed["video_urls"]
            if vid_urls and (len(image_paths) <= 1 or len(vid_urls) == 1):
                vid_dest = work_dir / "ig_fb_00.mp4"
                _download_media_file(vid_urls[0], vid_dest, max_bytes=45 * 1024 * 1024)

            if caption or image_paths or any(work_dir.glob("ig_*.mp4")):
                used_prefetched = True
        except Exception:
            used_prefetched = False

    if not used_prefetched:
        try:
            with yt_dlp.YoutubeDL(ydl_opts) as ydl:
                info = ydl.extract_info(url, download=True)
                if info:
                    entries = info.get("entries") or [info]
                    if len(entries) > 1:
                        content_type = "carousel"
                    first = entries[0] or info
                    title = first.get("title") or info.get("title") or ""
                    creator = (
                        first.get("uploader")
                        or first.get("channel")
                        or info.get("uploader")
                        or ""
                    )
                    caption = (
                        first.get("description")
                        or info.get("description")
                        or ""
                    )
                    thumb_url = first.get("thumbnail") or info.get("thumbnail") or ""
                    thumb_rel = _download_thumbnail(thumb_url, work_dir)
        except Exception as exc:
            embed = _fetch_embed_fallback(url, is_reel=is_reel)
            og_title, og_creator, og_desc, og_img = _fetch_og_fallback(url)

            creator = embed["creator"] or og_creator
            caption = embed["caption"] or og_desc
            title = og_title or (f"{creator} on Instagram" if creator else "")

            fallback_images: list[str] = list(embed["image_urls"])
            if og_img and og_img not in fallback_images:
                fallback_images.append(og_img)
            if len(fallback_images) > 1 or len(embed["video_urls"]) > 1:
                content_type = "carousel"

            for idx, img_url in enumerate(fallback_images[: settings.max_frames]):
                dest = work_dir / f"ig_fb_{idx:02d}.jpg"
                if _download_media_file(img_url, dest, max_bytes=12 * 1024 * 1024):
                    image_paths.append(dest)
                    if not thumb_rel:
                        thumb_rel = str(dest.relative_to(settings.media_dir)).replace("\\", "/")

            # Download video when it's a single reel/video OR no carousel slide images were downloaded
            video_urls = embed["video_urls"]
            if video_urls and (len(image_paths) <= 1 or len(video_urls) == 1):
                for idx, vid_url in enumerate(video_urls[:1]):
                    vid_dest = work_dir / f"ig_fb_{idx:02d}.mp4"
                    _download_media_file(vid_url, vid_dest, max_bytes=45 * 1024 * 1024)

            if not caption and not title and not image_paths and not any(work_dir.glob("ig_*.mp4")):
                return ExtractedContent(
                    platform="instagram",
                    content_type=content_type,
                    error=(
                        "Instagram blocked automated download (login or rate-limit). "
                        "Tip: Switch to Laptop/Auto mode, share screenshots of this post/carousel directly into the app, "
                        f"or configure INSTAGRAM_COOKIES_FILE / INSTAGRAM_COOKIES_B64. ({exc})"
                    ),
                )

    # Process downloaded video/image files
    downloaded_videos = [
        p for p in sorted(work_dir.glob("ig_*.*")) if p.suffix.lower() in (".mp4", ".mov", ".webm", ".mkv")
    ]
    downloaded_images = [
        p for p in sorted(work_dir.glob("ig_*.*")) if p.suffix.lower() in (".jpg", ".jpeg", ".png", ".webp")
    ]

    if downloaded_images:
        for img in downloaded_images[: settings.max_frames]:
            if img not in image_paths:
                image_paths.append(img)
        if not thumb_rel:
            thumb_rel = str(downloaded_images[0].relative_to(settings.media_dir)).replace("\\", "/")

    for vid_idx, vid in enumerate(downloaded_videos[:2]):
        frames = extract_key_frames(
            vid, work_dir / f"frames_{vid_idx}", max_frames=settings.max_frames
        )
        image_paths.extend(frames)
        if audio_path is None:
            audio_path = extract_audio_wav(vid, work_dir / "audio.wav")
        if not thumb_rel and frames:
            thumb_rel = str(frames[0].relative_to(settings.media_dir)).replace("\\", "/")
        try:
            vid.unlink(missing_ok=True)
        except Exception:
            pass

    if not image_paths and thumb_rel:
        thumb_abs = settings.media_dir / thumb_rel
        if thumb_abs.exists():
            image_paths.append(thumb_abs)

    image_paths = list(dict.fromkeys(image_paths))[: settings.max_frames]

    if not caption and not image_paths and not audio_path:
        return ExtractedContent(
            platform="instagram",
            content_type=content_type,
            error="Could not extract text or media from this Instagram post. Try sharing screenshots instead.",
        )

    return ExtractedContent(
        platform="instagram",
        content_type=content_type,
        title=title,
        creator=creator,
        description=caption,
        transcript="",
        thumbnail_path=thumb_rel,
        image_paths=image_paths,
        audio_path=audio_path,
    )
