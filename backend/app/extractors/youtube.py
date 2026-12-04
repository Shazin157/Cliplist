import re
from pathlib import Path
from typing import Optional
from urllib.parse import parse_qs, urlparse

import httpx
import yt_dlp

from app.config import settings
from app.extractors.media import extract_audio_wav, extract_key_frames, get_ffmpeg_exe
from app.extractors.types import ExtractedContent


def extract_youtube_video_id(url: str) -> Optional[str]:
    parsed = urlparse(url)
    host = parsed.netloc.lower()
    if "youtu.be" in host:
        vid = parsed.path.lstrip("/").split("/")[0]
        return vid or None
    if "/shorts/" in parsed.path:
        parts = [p for p in parsed.path.split("/") if p]
        if len(parts) >= 2 and parts[0] == "shorts":
            return parts[1]
    qs = parse_qs(parsed.query)
    if "v" in qs and qs["v"]:
        return qs["v"][0]
    return None


def fetch_youtube_transcript(video_id: str) -> str:
    try:
        from youtube_transcript_api import YouTubeTranscriptApi

        api = YouTubeTranscriptApi()
        transcript_list = api.fetch(video_id, languages=["en", "en-US", "en-GB"])
        lines = [entry.text.strip() for entry in transcript_list if getattr(entry, "text", "").strip()]
        return " ".join(lines)
    except Exception:
        # Try listing any available transcript and translating/fetching first available
        try:
            from youtube_transcript_api import YouTubeTranscriptApi

            api = YouTubeTranscriptApi()
            available = api.list(video_id)
            for t in available:
                fetched = t.fetch()
                lines = [entry.text.strip() for entry in fetched if getattr(entry, "text", "").strip()]
                if lines:
                    return " ".join(lines)
        except Exception:
            pass
    return ""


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


def _resolve_youtube_cookiefile() -> Optional[str]:
    """Return path to a Netscape cookies file from YOUTUBE_COOKIES_FILE or YOUTUBE_COOKIES_B64 if set."""
    import base64
    import os

    cookie_file = os.getenv("YOUTUBE_COOKIES_FILE", "").strip()
    if cookie_file and Path(cookie_file).is_file():
        return cookie_file

    cookie_b64 = os.getenv("YOUTUBE_COOKIES_B64", "").strip()
    if cookie_b64:
        try:
            decoded = base64.b64decode(cookie_b64)
            target = settings.data_dir / "youtube_cookies.txt"
            target.parent.mkdir(parents=True, exist_ok=True)
            if not target.exists() or target.read_bytes() != decoded:
                target.write_bytes(decoded)
            return str(target)
        except Exception:
            pass
    return None


def _fetch_youtube_fallback_metadata(video_id: str) -> dict[str, str]:
    """
    Lightweight HTTP fallback when yt-dlp is bot-blocked on datacenter IPs:
    1. YouTube oEmbed JSON (title, author_name, thumbnail_url)
    2. Standard YouTube watch page meta tags (og:title, description)
    """
    import html
    import httpx

    canonical_url = f"https://www.youtube.com/watch?v={video_id}"
    meta = {
        "title": "",
        "creator": "",
        "description": "",
        "thumbnail_url": f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg",
    }
    headers = {
        "User-Agent": (
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
            "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        ),
        "Accept-Language": "en-US,en;q=0.9",
    }
    try:
        with httpx.Client(timeout=12.0, follow_redirects=True, headers=headers) as client:
            try:
                oembed = client.get(
                    "https://www.youtube.com/oembed",
                    params={"url": canonical_url, "format": "json"},
                )
                if oembed.status_code == 200:
                    data = oembed.json()
                    meta["title"] = (data.get("title") or "").strip()
                    meta["creator"] = (data.get("author_name") or "").strip()
                    if data.get("thumbnail_url"):
                        meta["thumbnail_url"] = data["thumbnail_url"].strip()
            except Exception:
                pass

            try:
                page = client.get(canonical_url)
                if page.status_code == 200:
                    text = page.text
                    if not meta["title"]:
                        m_title = re.search(
                            r'<meta\s+(?:property="og:title"|name="title")\s+content="([^"]+)"',
                            text,
                            re.IGNORECASE,
                        )
                        if m_title:
                            meta["title"] = html.unescape(m_title.group(1)).strip()
                    m_desc = re.search(
                        r'<meta\s+(?:name="description"|property="og:description")\s+content="([^"]*)"',
                        text,
                        re.IGNORECASE,
                    )
                    if m_desc:
                        meta["description"] = html.unescape(m_desc.group(1)).strip()
            except Exception:
                pass
    except Exception:
        pass
    return meta


def extract_youtube(url: str, source_id: int) -> ExtractedContent:
    is_short = "/shorts/" in url.lower()
    content_type = "short" if is_short else "video"
    work_dir = settings.media_dir / f"source_{source_id}"
    work_dir.mkdir(parents=True, exist_ok=True)

    video_id = extract_youtube_video_id(url)
    canonical_watch_url = f"https://www.youtube.com/watch?v={video_id}" if video_id else url
    transcript = fetch_youtube_transcript(video_id) if video_id else ""

    title = ""
    creator = ""
    description = ""
    thumb_rel = ""
    duration = 0
    yt_dlp_error: Optional[Exception] = None
    cookiefile = _resolve_youtube_cookiefile()

    ydl_opts = {
        "quiet": True,
        "no_warnings": True,
        "skip_download": True,
        "noplaylist": True,
        "extractor_args": {
            "youtube": {
                "player_client": ["android_vr", "tv", "ios", "web"],
            }
        },
    }
    if cookiefile:
        ydl_opts["cookiefile"] = cookiefile

    try:
        with yt_dlp.YoutubeDL(ydl_opts) as ydl:
            info = ydl.extract_info(url, download=False)
            if info:
                title = info.get("title") or ""
                creator = info.get("uploader") or info.get("channel") or ""
                description = info.get("description") or ""
                duration = int(info.get("duration") or 0)
                thumb_url = info.get("thumbnail") or ""
                thumb_rel = _download_thumbnail(thumb_url, work_dir)
    except Exception as exc:
        yt_dlp_error = exc

    image_paths: list[Path] = []
    audio_path: Optional[Path] = None

    # For Shorts (often have on-screen lists/text overlays) or videos without a transcript,
    # download a lightweight format and sample key frames + audio when yt-dlp isn't bot-blocked.
    should_sample_video = (is_short or not transcript.strip()) and yt_dlp_error is None
    if should_sample_video and (duration == 0 or duration <= 600):
        ffmpeg_exe = get_ffmpeg_exe()
        dl_opts = {
            "quiet": True,
            "no_warnings": True,
            "noplaylist": True,
            "format": "worst[ext=mp4]/worstvideo[ext=mp4]+worstaudio/worst",
            "outtmpl": str(work_dir / "video.%(ext)s"),
            "merge_output_format": "mp4",
            "extractor_args": {
                "youtube": {
                    "player_client": ["android_vr", "tv", "ios", "web"],
                }
            },
        }
        if cookiefile:
            dl_opts["cookiefile"] = cookiefile
        if ffmpeg_exe:
            dl_opts["ffmpeg_location"] = ffmpeg_exe
        try:
            with yt_dlp.YoutubeDL(dl_opts) as ydl:
                ydl.download([url])
            candidates = list(work_dir.glob("video.*"))
            if candidates:
                downloaded = candidates[0]
                image_paths = extract_key_frames(
                    downloaded, work_dir / "frames", max_frames=settings.max_frames
                )
                if not transcript.strip():
                    audio_path = extract_audio_wav(downloaded, work_dir / "audio.wav")
                # Remove heavy raw video after sampling frames & audio
                try:
                    downloaded.unlink(missing_ok=True)
                except Exception:
                    pass
        except Exception:
            pass

    # If yt-dlp metadata/download failed or was incomplete (e.g. datacenter IP bot check),
    # gather oEmbed + page metadata + hqdefault thumbnail and let Gemini watch canonical URL directly.
    if (yt_dlp_error is not None or not title) and video_id:
        fallback = _fetch_youtube_fallback_metadata(video_id)
        title = title or fallback["title"]
        creator = creator or fallback["creator"]
        description = description or fallback["description"]
        if not thumb_rel and fallback["thumbnail_url"]:
            thumb_rel = _download_thumbnail(fallback["thumbnail_url"], work_dir)

    can_use_gemini_video = bool(video_id and settings.gemini_api_key.strip())
    has_sampled_video = bool(image_paths) or (audio_path is not None)
    remote_video_url = canonical_watch_url if (video_id and not has_sampled_video) else ""

    if yt_dlp_error is not None and not transcript and not title and not can_use_gemini_video:
        return ExtractedContent(
            platform="youtube",
            content_type=content_type,
            error=f"Could not fetch YouTube video metadata: {yt_dlp_error}",
        )

    # Fallback: include thumbnail in images if no frames were sampled
    if not image_paths and thumb_rel:
        thumb_abs = settings.media_dir / thumb_rel
        if thumb_abs.exists():
            image_paths.append(thumb_abs)

    # Clean up excessive whitespace in description
    description = re.sub(r"\n{3,}", "\n\n", description).strip()

    return ExtractedContent(
        platform="youtube",
        content_type=content_type,
        title=title,
        creator=creator,
        description=description,
        transcript=transcript,
        thumbnail_path=thumb_rel,
        image_paths=image_paths,
        audio_path=audio_path,
        remote_video_url=remote_video_url,
    )
