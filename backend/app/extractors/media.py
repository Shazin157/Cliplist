import base64
import io
import shutil
import subprocess
from pathlib import Path
from typing import Optional

from PIL import Image


def get_ffmpeg_exe() -> Optional[str]:
    system_ffmpeg = shutil.which("ffmpeg")
    if system_ffmpeg:
        return system_ffmpeg
    try:
        import imageio_ffmpeg
        return imageio_ffmpeg.get_ffmpeg_exe()
    except Exception:
        return None


def probe_duration_seconds(video_path: Path) -> float:
    """Estimate duration using ffmpeg stderr output when ffprobe isn't bundled."""
    ffmpeg = get_ffmpeg_exe()
    if not ffmpeg or not video_path.exists():
        return 0.0
    try:
        proc = subprocess.run(
            [ffmpeg, "-i", str(video_path)],
            capture_output=True,
            text=True,
            timeout=15,
        )
        for line in proc.stderr.splitlines():
            if "Duration:" in line:
                # Format: Duration: 00:01:23.45,
                part = line.split("Duration:")[1].split(",")[0].strip()
                hms = part.split(":")
                if len(hms) == 3:
                    return float(hms[0]) * 3600 + float(hms[1]) * 60 + float(hms[2])
    except Exception:
        pass
    return 0.0


def extract_key_frames(
    video_path: Path,
    output_dir: Path,
    max_frames: int = 12,
) -> list[Path]:
    """Sample evenly spaced frames from a video using ffmpeg."""
    ffmpeg = get_ffmpeg_exe()
    if not ffmpeg or not video_path.exists():
        return []

    output_dir.mkdir(parents=True, exist_ok=True)
    duration = probe_duration_seconds(video_path)

    # Choose sampling fps so we capture ~max_frames evenly across the video
    if duration > 1.0:
        fps = max(0.05, min(2.0, max_frames / duration))
    else:
        fps = 1.0

    pattern = str(output_dir / "frame_%02d.jpg")
    cmd = [
        ffmpeg,
        "-y",
        "-i",
        str(video_path),
        "-vf",
        f"fps={fps:.4f},scale='min(1280,iw)':-1",
        "-frames:v",
        str(max_frames),
        "-q:v",
        "3",
        pattern,
    ]
    try:
        subprocess.run(cmd, capture_output=True, timeout=60, check=False)
    except Exception:
        return []

    return sorted(output_dir.glob("frame_*.jpg"))[:max_frames]


def extract_audio_wav(video_path: Path, output_wav: Path) -> Optional[Path]:
    """Extract 16kHz mono wav audio for local speech transcription if needed."""
    ffmpeg = get_ffmpeg_exe()
    if not ffmpeg or not video_path.exists():
        return None
    output_wav.parent.mkdir(parents=True, exist_ok=True)
    cmd = [
        ffmpeg,
        "-y",
        "-i",
        str(video_path),
        "-vn",
        "-acodec",
        "pcm_s16le",
        "-ar",
        "16000",
        "-ac",
        "1",
        str(output_wav),
    ]
    try:
        proc = subprocess.run(cmd, capture_output=True, timeout=60, check=False)
        if proc.returncode == 0 and output_wav.exists() and output_wav.stat().st_size > 0:
            return output_wav
    except Exception:
        pass
    return None


def image_to_resized_jpeg_b64(image_path: Path, max_dim: int = 1024) -> tuple[str, str]:
    """Load an image, resize safely for LLM vision limits, and return (base64_str, mime_type)."""
    with Image.open(image_path) as img:
        rgb = img.convert("RGB")
        rgb.thumbnail((max_dim, max_dim))
        buf = io.BytesIO()
        rgb.save(buf, format="JPEG", quality=85)
        b64 = base64.b64encode(buf.getvalue()).decode("ascii")
        return b64, "image/jpeg"
