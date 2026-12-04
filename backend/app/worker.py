import asyncio
import logging
from pathlib import Path
from typing import Optional

from app.ai.extractor import run_hybrid_extraction
from app.config import settings
from app.db import db
from app.extractors.instagram import extract_instagram
from app.extractors.types import ExtractedContent
from app.extractors.youtube import extract_youtube


logger = logging.getLogger("cliplist.worker")


class ScanWorker:
    def __init__(self) -> None:
        self.queue: Optional[asyncio.Queue[int]] = None
        self._loop: Optional[asyncio.AbstractEventLoop] = None
        self._task: Optional[asyncio.Task] = None
        self._running = False

    def start(self) -> None:
        self._loop = asyncio.get_running_loop()
        if self._task is None or self._task.done():
            self.queue = asyncio.Queue()
            self._running = True
            self._task = asyncio.create_task(self._run_loop())
            for sid in db.list_incomplete_source_ids():
                self.enqueue(sid)

    async def stop(self) -> None:
        self._running = False
        if self._task and not self._task.done():
            self._task.cancel()
            try:
                await self._task
            except asyncio.CancelledError:
                pass
        self.queue = None
        self._loop = None

    def enqueue(self, source_id: int) -> None:
        if self.queue is None or self._loop is None:
            return
        try:
            running = asyncio.get_running_loop()
        except RuntimeError:
            running = None
        if running is self._loop:
            self.queue.put_nowait(source_id)
        else:
            self._loop.call_soon_threadsafe(self.queue.put_nowait, source_id)

    async def _run_loop(self) -> None:
        assert self.queue is not None
        while self._running:
            try:
                source_id = await self.queue.get()
                try:
                    await self.process_source(source_id)
                except Exception as exc:
                    logger.exception("Unhandled error scanning source %s", source_id)
                    db.set_source_status(source_id, "failed", str(exc))
                finally:
                    self.queue.task_done()
            except asyncio.CancelledError:
                break

    async def process_source(self, source_id: int) -> None:
        src = db.get_source_raw(source_id)
        if not src:
            return

        db.set_source_status(source_id, "processing", "")
        platform = src["platform"]
        content_type = src["content_type"]
        url = src["normalized_url"]
        user_notes = src.get("user_notes") or ""
        ai_mode_override = src.get("ai_mode_override")

        if content_type == "screenshot" or src.get("media_files"):
            image_paths = [
                settings.media_dir / rel
                for rel in (src.get("media_files") or [])
                if (settings.media_dir / rel).exists()
            ]
            content = ExtractedContent(
                platform=platform,
                content_type="screenshot",
                title=src.get("title") or "Shared Screenshots",
                description=user_notes,
                thumbnail_path=src.get("thumbnail_path") or "",
                image_paths=image_paths,
            )
        elif platform == "youtube":
            content = await asyncio.to_thread(extract_youtube, url, source_id)
        elif platform == "instagram":
            content = await asyncio.to_thread(extract_instagram, url, source_id)
        else:
            content = ExtractedContent(
                platform=platform,
                content_type="link",
                title=src.get("title") or url,
                description=f"URL: {url}\nNotes: {user_notes}".strip(),
            )

        if content.error:
            db.set_source_status(source_id, "failed", content.error)
            return

        result, provider_label = await run_hybrid_extraction(
            content,
            user_notes=user_notes,
            source_url=url,
            ai_mode_override=ai_mode_override,
        )

        db.save_extraction_result(
            source_id,
            content_type=content.content_type,
            creator=content.creator,
            thumbnail_path=content.thumbnail_path,
            raw_caption=content.description,
            raw_transcript=content.transcript,
            ai_provider=provider_label,
            result=result,
        )


scan_worker = ScanWorker()
