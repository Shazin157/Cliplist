from pathlib import Path
from typing import Optional

import httpx
import yt_dlp

from app.config import settings
from app.extractors.media import extract_audio_wav, extract_key_frames, get_ffmpeg_exe
from app.extractors.types import ExtractedContent


def _download_thumbnail(thumb_url: str, dest_dir: Path) -> str:
    if not thumb_url:
        return ""
    dest_dir.mkdir(parents=True, exist_ok=True)
    dest = dest_dir / "thumb.jpg"
    try:
        with httpx.Client(timeout=15.0, follow_redirects=True) as client:
            resp = client.get(thumb_url)
            if resp.status_code == 200 and resp.content:
                dest.write_bytes(resp.content)
                return str(dest.relative_to(settings.media_dir)).replace("\\", "/")
    except Exception:
        pass
    return ""


def _fetch_og_fallback(url: str) -> tuple[str, str, str]:
    """Lightweight OpenGraph fallback if yt-dlp cannot download an IG post."""
    try:
        headers = {
            "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36"
        }
        with httpx.Client(timeout=15.0, follow_redirects=True, headers=headers) as client:
            resp = client.get(url)
            if resp.status_code != 200:
                return "", "", ""
            html = resp.text
            import re

            def _meta(prop: str) -> str:
                m = re.search(
                    rf'<meta[^>]+property=["\']{prop}["\'][^>]+content=["\']([^"\']*)["\']',
                    html,
                    re.IGNORECASE,
                )
                return m.group(1) if m else ""

            return _meta("og:title"), _meta("og:description"), _meta("og:image")
    except Exception:
        return "", "", ""


def extract_instagram(url: str, source_id: int) -> ExtractedContent:
    is_reel = "/reel/" in url.lower() or "/tv/" in url.lower()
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
    if settings.instagram_cookies_file:
        cookie_path = Path(settings.instagram_cookies_file)
        if cookie_path.exists():
            ydl_opts["cookiefile"] = str(cookie_path)

    title = ""
    creator = ""
    caption = ""
    thumb_rel = ""
    image_paths: list[Path] = []
    audio_path: Optional[Path] = None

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
        og_title, og_desc, og_img = _fetch_og_fallback(url)
        if og_desc or og_title:
            title = og_title
            caption = og_desc
            thumb_rel = _download_thumbnail(og_img, work_dir)
            if thumb_rel:
                image_paths.append(settings.media_dir / thumb_rel)
        else:
            return ExtractedContent(
                platform="instagram",
                content_type=content_type,
                error=(
                    "Instagram blocked automated download (login or rate-limit). "
                    "Tip: Share screenshots of this post/carousel directly into the app, "
                    f"or configure INSTAGRAM_COOKIES_FILE in .env. ({exc})"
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
        image_paths.extend(downloaded_images[: settings.max_frames])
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

    image_paths = image_paths[: settings.max_frames]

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
