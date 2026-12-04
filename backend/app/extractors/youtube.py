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


def extract_youtube(url: str, source_id: int) -> ExtractedContent:
    is_short = "/shorts/" in url.lower()
    content_type = "short" if is_short else "video"
    work_dir = settings.media_dir / f"source_{source_id}"
    work_dir.mkdir(parents=True, exist_ok=True)

    video_id = extract_youtube_video_id(url)
    transcript = fetch_youtube_transcript(video_id) if video_id else ""

    title = ""
    creator = ""
    description = ""
    thumb_rel = ""
    duration = 0

    ydl_opts = {
        "quiet": True,
        "no_warnings": True,
        "skip_download": True,
        "noplaylist": True,
    }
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
        if not transcript:
            return ExtractedContent(
                platform="youtube",
                content_type=content_type,
                error=f"Could not fetch YouTube video metadata: {exc}",
            )

    image_paths: list[Path] = []
    audio_path: Optional[Path] = None

    # For Shorts (often have on-screen lists/text overlays) or videos without a transcript,
    # download a lightweight format and sample key frames + audio.
    should_sample_video = is_short or not transcript.strip()
    if should_sample_video and (duration == 0 or duration <= 600):
        ffmpeg_exe = get_ffmpeg_exe()
        video_file = work_dir / "video.mp4"
        dl_opts = {
            "quiet": True,
            "no_warnings": True,
            "noplaylist": True,
            "format": "worst[ext=mp4]/worstvideo[ext=mp4]+worstaudio/worst",
            "outtmpl": str(work_dir / "video.%(ext)s"),
            "merge_output_format": "mp4",
        }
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
    )
