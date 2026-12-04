from dataclasses import dataclass, field
from pathlib import Path
from typing import Optional


@dataclass
class ExtractedContent:
    platform: str
    content_type: str
    title: str = ""
    creator: str = ""
    description: str = ""
    transcript: str = ""
    thumbnail_path: str = ""
    image_paths: list[Path] = field(default_factory=list)
    audio_path: Optional[Path] = None
    remote_video_url: str = ""
    error: str = ""
