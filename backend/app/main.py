import base64
import io
import json
import shutil
import uuid
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Optional

from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, Query, Request, UploadFile
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse
from PIL import Image

from app.ai.local_client import list_ollama_models
from app.config import settings
from app.db import db, utc_now_iso
from app.schemas import (
    CATEGORIES,
    HealthOut,
    IdeaItemCreate,
    IdeaItemOut,
    IdeaItemPatch,
    PrefetchedMediaSchema,
    RescanRequest,
    ShareResponse,
    ShareUrlRequest,
    SourceDetailOut,
    SourceSummaryOut,
    SyncOut,
)
from app.security import enforce_rate_limit, is_authorized, validate_public_http_url, verify_api_key
from app.url_utils import detect_platform, extract_first_url, normalize_url
from app.worker import scan_worker


@asynccontextmanager
async def lifespan(_app: FastAPI):
    settings.ensure_dirs()
    scan_worker.start()
    yield
    await scan_worker.stop()


app = FastAPI(title=settings.app_name, version="0.2.0", lifespan=lifespan)

origins = [o.strip() for o in settings.allowed_origins.split(",") if o.strip()] or ["*"]
app.add_middleware(
    CORSMiddleware,
    allow_origins=origins,
    allow_credentials=False if origins == ["*"] else True,
    allow_methods=["*"],
    allow_headers=["*"],
)

settings.ensure_dirs()


@app.get("/health", response_model=HealthOut)
async def health(
    x_api_key: Optional[str] = Header(default=None, alias="X-API-Key"),
    authorization: Optional[str] = Header(default=None, alias="Authorization"),
) -> HealthOut:
    auth_required = bool(settings.api_token.strip())
    if auth_required and not is_authorized(x_api_key, authorization):
        # Minimal status only until client supplies valid API key
        return HealthOut(
            status="ok",
            auth_required=True,
            authenticated=False,
            cloud_mode=settings.cloud_mode,
        )

    ollama_ok, models = (False, []) if settings.cloud_mode else await list_ollama_models()
    total_sources, total_items = db.get_counts()
    return HealthOut(
        status="ok",
        auth_required=auth_required,
        authenticated=True,
        cloud_mode=settings.cloud_mode,
        active_ai_mode=settings.ai_mode,
        gemini_configured=bool(settings.gemini_api_key.strip()),
        ollama_reachable=ollama_ok,
        ollama_models=models,
        total_sources=total_sources,
        total_items=total_items,
    )


@app.get("/media/{file_path:path}", dependencies=[Depends(verify_api_key)])
def get_media(file_path: str) -> FileResponse:
    media_root = settings.media_dir.resolve()
    target = (media_root / file_path).resolve()
    if not target.is_relative_to(media_root) or not target.is_file():
        raise HTTPException(status_code=404, detail="Media file not found")
    return FileResponse(target)


@app.get("/categories", response_model=list[str], dependencies=[Depends(verify_api_key)])
def get_categories() -> list[str]:
    return CATEGORIES


@app.get("/sync", response_model=SyncOut, dependencies=[Depends(verify_api_key)])
def sync_all(since: Optional[str] = Query(default=None)) -> SyncOut:
    return SyncOut(sources=db.get_all_sources_detail(since=since), server_time=utc_now_iso())


def _save_prefetched_media(source_id: int, prefetched: Optional[PrefetchedMediaSchema]) -> None:
    if prefetched is None:
        return
    if not (
        prefetched.embed_html.strip()
        or prefetched.title.strip()
        or prefetched.creator.strip()
        or prefetched.caption.strip()
        or prefetched.images_b64
    ):
        return

    work_dir = settings.media_dir / f"source_{source_id}"
    work_dir.mkdir(parents=True, exist_ok=True)
    saved_images: list[str] = []

    for idx, b64_str in enumerate(prefetched.images_b64[: settings.max_frames]):
        raw_b64 = b64_str.strip()
        if not raw_b64:
            continue
        if "," in raw_b64 and raw_b64.lower().startswith("data:"):
            raw_b64 = raw_b64.split(",", 1)[1]
        try:
            raw_bytes = base64.b64decode(raw_b64, validate=True)
        except Exception:
            continue
        if not raw_bytes or len(raw_bytes) > settings.max_upload_bytes:
            continue
        try:
            with Image.open(io.BytesIO(raw_bytes)) as img:
                img.verify()
                fmt = (img.format or "JPEG").upper()
        except Exception:
            continue
        ext = {"PNG": ".png", "WEBP": ".webp"}.get(fmt, ".jpg")
        dest = work_dir / f"ig_pre_{idx:02d}{ext}"
        dest.write_bytes(raw_bytes)
        saved_images.append(dest.name)

    meta = {
        "embed_html": prefetched.embed_html,
        "title": prefetched.title,
        "creator": prefetched.creator,
        "caption": prefetched.caption,
        "image_files": saved_images,
    }
    (work_dir / "prefetched.json").write_text(json.dumps(meta), encoding="utf-8")


@app.post("/sources/share", response_model=ShareResponse, dependencies=[Depends(verify_api_key)])
def share_url(payload: ShareUrlRequest, request: Request) -> ShareResponse:
    enforce_rate_limit(request)
    extracted = extract_first_url(payload.url)
    if not extracted.lower().startswith(("http://", "https://")):
        raise HTTPException(status_code=400, detail="No valid URL found in shared text")
    validate_public_http_url(extracted)

    normalized, platform = normalize_url(extracted)
    existing = db.get_source_by_normalized_url(normalized)
    if existing:
        if existing.status == "failed" or (payload.prefetched is not None and existing.status != "completed"):
            _save_prefetched_media(existing.id, payload.prefetched)
            db.set_source_status(existing.id, "queued", "", ai_mode_override=payload.ai_mode)
            scan_worker.enqueue(existing.id)
            detail = db.get_source_detail(existing.id)
            updated = SourceSummaryOut(**detail.model_dump()) if detail else existing
            return ShareResponse(
                source=updated,
                deduplicated=False,
                message="Re-queued for scanning",
            )
        return ShareResponse(
            source=existing,
            deduplicated=True,
            message="Already saved in your library",
        )

    created = db.create_source(
        url=extracted,
        normalized_url=normalized,
        platform=platform,
        user_notes=payload.notes.strip(),
        ai_mode_override=payload.ai_mode,
    )
    _save_prefetched_media(created.id, payload.prefetched)
    scan_worker.enqueue(created.id)
    return ShareResponse(
        source=created,
        deduplicated=False,
        message="Queued for scanning",
    )


@app.post("/sources/upload", response_model=ShareResponse, dependencies=[Depends(verify_api_key)])
async def upload_screenshots(
    request: Request,
    files: list[UploadFile] = File(...),
    url: str = Form(default=""),
    notes: str = Form(default=""),
    ai_mode: Optional[str] = Form(default=None),
) -> ShareResponse:
    enforce_rate_limit(request)
    if not files:
        raise HTTPException(status_code=400, detail="Please attach at least one screenshot or image")

    cleaned_url = extract_first_url(url) if url.strip() else ""
    if cleaned_url.lower().startswith(("http://", "https://")):
        validate_public_http_url(cleaned_url)
        normalized, platform = normalize_url(cleaned_url)
        existing = db.get_source_by_normalized_url(normalized)
        unique_norm = f"{normalized}#shot-{uuid.uuid4().hex[:8]}" if existing else normalized
    else:
        platform = detect_platform(cleaned_url) if cleaned_url else "manual"
        unique_norm = f"manual://screenshot/{uuid.uuid4().hex}"
        cleaned_url = unique_norm

    upload_id = uuid.uuid4().hex[:10]
    upload_dir = settings.media_dir / f"upload_{upload_id}"
    upload_dir.mkdir(parents=True, exist_ok=True)

    saved_rel_paths: list[str] = []
    for idx, up in enumerate(files[: settings.max_frames]):
        content_bytes = await up.read()
        if not content_bytes:
            continue
        if len(content_bytes) > settings.max_upload_bytes:
            raise HTTPException(status_code=413, detail="Uploaded image exceeds 10 MB limit")

        try:
            with Image.open(io.BytesIO(content_bytes)) as img:
                img.verify()
        except Exception:
            raise HTTPException(status_code=400, detail="Uploaded file is not a valid image")

        ext = Path(up.filename or "shot.jpg").suffix.lower()
        if ext not in (".jpg", ".jpeg", ".png", ".webp"):
            ext = ".jpg"
        dest = upload_dir / f"shot_{idx:02d}{ext}"
        dest.write_bytes(content_bytes)
        saved_rel_paths.append(str(dest.relative_to(settings.media_dir)).replace("\\", "/"))

    if not saved_rel_paths:
        raise HTTPException(status_code=400, detail="Uploaded files were empty")

    mode_val = ai_mode if ai_mode in ("hybrid", "gemini", "local") else None
    created = db.create_source(
        url=cleaned_url,
        normalized_url=unique_norm,
        platform=platform,
        content_type="screenshot",
        user_notes=notes.strip(),
        ai_mode_override=mode_val,
        media_files=saved_rel_paths,
        thumbnail_path=saved_rel_paths[0],
        title="Shared Screenshots",
    )
    scan_worker.enqueue(created.id)
    return ShareResponse(
        source=created,
        deduplicated=False,
        message="Screenshots uploaded and queued for scanning",
    )


@app.get("/sources", response_model=list[SourceSummaryOut], dependencies=[Depends(verify_api_key)])
def list_sources(
    q: str = Query(default=""),
    category: str = Query(default=""),
    platform: str = Query(default=""),
    status: str = Query(default=""),
    tag: str = Query(default=""),
    limit: int = Query(default=100, ge=1, le=500),
    offset: int = Query(default=0, ge=0),
) -> list[SourceSummaryOut]:
    return db.list_sources(
        q=q,
        category=category,
        platform=platform,
        status=status,
        tag=tag,
        limit=limit,
        offset=offset,
    )


@app.get("/sources/{source_id}", response_model=SourceDetailOut, dependencies=[Depends(verify_api_key)])
def get_source(source_id: int) -> SourceDetailOut:
    detail = db.get_source_detail(source_id)
    if not detail:
        raise HTTPException(status_code=404, detail="Saved idea not found")
    return detail


@app.post("/sources/{source_id}/rescan", response_model=SourceSummaryOut, dependencies=[Depends(verify_api_key)])
def rescan_source(source_id: int, payload: Optional[RescanRequest] = None) -> SourceSummaryOut:
    raw = db.get_source_raw(source_id)
    if not raw:
        raise HTTPException(status_code=404, detail="Saved idea not found")
    if payload and payload.prefetched is not None:
        _save_prefetched_media(source_id, payload.prefetched)
    ai_mode = payload.ai_mode if payload else None
    db.set_source_status(source_id, "queued", "", ai_mode_override=ai_mode)
    scan_worker.enqueue(source_id)
    detail = db.get_source_detail(source_id)
    assert detail is not None
    return SourceSummaryOut(**detail.model_dump())


@app.post("/sources/{source_id}/items", response_model=IdeaItemOut, dependencies=[Depends(verify_api_key)])
def add_item(source_id: int, payload: IdeaItemCreate) -> IdeaItemOut:
    item = db.add_item(source_id, payload)
    if not item:
        raise HTTPException(status_code=404, detail="Saved idea not found")
    return item


@app.patch("/items/{item_id}", response_model=IdeaItemOut, dependencies=[Depends(verify_api_key)])
def patch_item(item_id: int, payload: IdeaItemPatch) -> IdeaItemOut:
    item = db.patch_item(item_id, payload)
    if not item:
        raise HTTPException(status_code=404, detail="Item not found")
    return item


@app.delete("/items/{item_id}", dependencies=[Depends(verify_api_key)])
def delete_item(item_id: int) -> dict[str, bool]:
    ok = db.delete_item(item_id)
    if not ok:
        raise HTTPException(status_code=404, detail="Item not found")
    return {"deleted": True}


@app.delete("/sources/{source_id}", dependencies=[Depends(verify_api_key)])
def delete_source(source_id: int) -> dict[str, bool]:
    raw = db.get_source_raw(source_id)
    if not raw:
        raise HTTPException(status_code=404, detail="Saved idea not found")
    ok = db.delete_source(source_id)
    source_media_dir = settings.media_dir / f"source_{source_id}"
    if source_media_dir.exists():
        shutil.rmtree(source_media_dir, ignore_errors=True)
    return {"deleted": ok}
