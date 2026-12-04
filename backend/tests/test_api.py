import io
import time
from pathlib import Path
from unittest.mock import AsyncMock, patch

import pytest
from fastapi.testclient import TestClient
from PIL import Image

from app.ai.prompt import parse_extraction_json
from app.db import Database
from app.extractors.media import get_ffmpeg_exe
from app.extractors.types import ExtractedContent
from app.schemas import ExtractionResult, ExtractedItemSchema
from app.url_utils import extract_first_url, normalize_url


def test_url_normalization_and_extraction():
    raw_yt = "Check out this video! https://youtu.be/dQw4w9WgXcQ?si=abc123&feature=share"
    extracted = extract_first_url(raw_yt)
    assert extracted == "https://youtu.be/dQw4w9WgXcQ?si=abc123&feature=share"
    norm, plat = normalize_url(extracted)
    assert norm == "https://www.youtube.com/watch?v=dQw4w9WgXcQ"
    assert plat == "youtube"

    norm_short, plat_short = normalize_url("https://youtube.com/shorts/XYZ123abc?si=999")
    assert norm_short == "https://www.youtube.com/shorts/XYZ123abc"
    assert plat_short == "youtube"

    norm_ig, plat_ig = normalize_url("https://www.instagram.com/reel/C9AbCdEf123/?igsh=MzRlODBiNWFlZA==")
    assert norm_ig == "https://www.instagram.com/reel/C9AbCdEf123/"
    assert plat_ig == "instagram"


def test_parse_extraction_json_with_fences():
    raw = """Here is the result:
    ```json
    {
      "title": "Top 3 Tokyo Ramen Spots",
      "summary": "Three must-try ramen shops in Tokyo.",
      "category": "Food & Recipes",
      "is_list": true,
      "tags": ["#tokyo", "ramen", "Ramen"],
      "links": [
        {"label": "Tokyo Food Map", "url": "roadmap.sh/devops"}
      ],
      "items": [
        {"title": "Fuunji", "details": "Shinjuku tsukemen", "item_type": "restaurant", "group_name": "Shinjuku"},
        {"title": "Fuunji", "details": "duplicate", "item_type": "place", "group_name": "Shinjuku"},
        {"title": "Afuri", "details": "Yuzu shio ramen", "item_type": "place", "group_name": "Ebisu", "url": "https://afuri.com"}
      ]
    }
    ```"""
    res = parse_extraction_json(
        raw,
        source_texts=("Check https://github.com/awesome/ramen for more",),
        source_url="https://www.instagram.com/reel/abc/",
    )
    assert res.title == "Top 3 Tokyo Ramen Spots"
    assert res.category == "Food & Recipes"
    assert res.is_list is True
    assert len(res.items) == 2
    assert res.items[0].item_type == "place"
    assert res.items[0].group_name == "Shinjuku"
    assert res.items[1].title == "Afuri"
    assert res.items[1].url == "https://afuri.com"
    urls = {l.url for l in res.links}
    assert "https://roadmap.sh/devops" in urls
    assert "https://afuri.com" in urls
    assert "https://github.com/awesome/ramen" in urls


def test_ffmpeg_bundled_available():
    exe = get_ffmpeg_exe()
    assert exe is not None and Path(exe).exists()


def test_api_end_to_end_with_mocked_ai(tmp_path: Path, monkeypatch):
    # Isolate DB and media dir per test
    from app import config, db as db_mod, main as main_mod, worker as worker_mod

    test_db = Database(tmp_path / "test_ideas.db")
    monkeypatch.setattr(config.settings, "data_dir", tmp_path)
    monkeypatch.setattr(db_mod, "db", test_db)
    monkeypatch.setattr(main_mod, "db", test_db)
    monkeypatch.setattr(worker_mod, "db", test_db)

    fake_content = ExtractedContent(
        platform="youtube",
        content_type="short",
        title="3 Free AI Coding Tools",
        creator="DevCreator",
        description="1. Cursor 2. Windsurf 3. Ollama",
        transcript="Here are three tools you should try today.",
    )
    fake_result = ExtractionResult(
        title="3 Free AI Coding Tools",
        summary="A quick roundup of local and cloud coding tools.",
        category="Tools & Apps",
        tags=["ai", "coding", "tools"],
        items=[
            ExtractedItemSchema(title="Ollama", details="Run LLMs locally", item_type="tool"),
            ExtractedItemSchema(title="yt-dlp", details="Download media metadata", item_type="tool"),
        ],
    )

    with (
        patch("app.worker.extract_youtube", return_value=fake_content),
        patch(
            "app.worker.run_hybrid_extraction",
            new=AsyncMock(return_value=(fake_result, "gemini:gemini-2.5-flash")),
        ),
        TestClient(main_mod.app) as client,
    ):
        health = client.get("/health")
        assert health.status_code == 200
        assert health.json()["status"] == "ok"

        # Share URL
        r1 = client.post(
            "/sources/share",
            json={"url": "Watch this https://youtube.com/shorts/abc123?si=trackme"},
        )
        assert r1.status_code == 200
        assert r1.json()["deduplicated"] is False
        source_id = r1.json()["source"]["id"]

        # Duplicate URL with different tracking param
        r2 = client.post(
            "/sources/share",
            json={"url": "https://www.youtube.com/shorts/abc123?si=other"},
        )
        assert r2.status_code == 200
        assert r2.json()["deduplicated"] is True
        assert r2.json()["source"]["id"] == source_id

        # Wait briefly for background worker
        detail = None
        for _ in range(30):
            res = client.get(f"/sources/{source_id}")
            assert res.status_code == 200
            detail = res.json()
            if detail["status"] == "completed":
                break
            time.sleep(0.05)

        assert detail is not None
        assert detail["status"] == "completed"
        assert detail["category"] == "Tools & Apps"
        assert len(detail["items"]) == 2

        # Search via FTS5 inside item details ("LLMs")
        search = client.get("/sources", params={"q": "LLMs"})
        assert search.status_code == 200
        assert len(search.json()) == 1
        assert search.json()[0]["id"] == source_id

        # Toggle item check + add user note
        item_id = detail["items"][0]["id"]
        patch_res = client.patch(
            f"/items/{item_id}",
            json={"is_checked": True, "user_notes": "Installed on Windows"},
        )
        assert patch_res.status_code == 200
        assert patch_res.json()["is_checked"] is True
        assert patch_res.json()["user_notes"] == "Installed on Windows"

        # Manual item add
        add_res = client.post(
            f"/sources/{source_id}/items",
            json={"title": "FastAPI", "details": "Backend framework", "item_type": "tool"},
        )
        assert add_res.status_code == 200

        # Screenshot upload endpoint
        img = Image.new("RGB", (64, 64), color=(255, 0, 0))
        buf = io.BytesIO()
        img.save(buf, format="JPEG")
        buf.seek(0)
        up_res = client.post(
            "/sources/upload",
            files={"files": ("shot.jpg", buf, "image/jpeg")},
            data={"url": "https://www.instagram.com/p/Test123/", "notes": "IG carousel"},
        )
        assert up_res.status_code == 200
        shot_id = up_res.json()["source"]["id"]

        for _ in range(30):
            s_det = client.get(f"/sources/{shot_id}").json()
            if s_det["status"] == "completed":
                break
            time.sleep(0.05)
        assert s_det["status"] == "completed"

        # Delete source
        del_res = client.delete(f"/sources/{source_id}")
        assert del_res.status_code == 200
        assert client.get(f"/sources/{source_id}").status_code == 404


def test_security_auth_ssrf_and_sync(tmp_path: Path, monkeypatch):
    from app import config, db as db_mod, main as main_mod, worker as worker_mod

    test_db = Database(tmp_path / "sec_ideas.db")
    monkeypatch.setattr(config.settings, "data_dir", tmp_path)
    monkeypatch.setattr(config.settings, "api_token", "super-secret-token-123")
    monkeypatch.setattr(db_mod, "db", test_db)
    monkeypatch.setattr(main_mod, "db", test_db)
    monkeypatch.setattr(worker_mod, "db", test_db)

    fake_content = ExtractedContent(
        platform="youtube",
        content_type="short",
        title="Security Tips",
        description="Use HTTPS",
    )
    fake_result = ExtractionResult(
        title="Security Tips",
        summary="Keep tokens safe.",
        category="How-To & Tips",
        is_list=True,
        items=[ExtractedItemSchema(title="Use X-API-Key", details="Protect public server")],
    )

    with (
        patch("app.worker.extract_youtube", return_value=fake_content),
        patch(
            "app.worker.run_hybrid_extraction",
            new=AsyncMock(return_value=(fake_result, "gemini:gemini-2.5-flash")),
        ),
        TestClient(main_mod.app) as client,
    ):
        # Unauthenticated /health hides counts & returns auth_required=True, authenticated=False
        h_anon = client.get("/health")
        assert h_anon.status_code == 200
        assert h_anon.json()["auth_required"] is True
        assert h_anon.json()["authenticated"] is False
        assert h_anon.json()["total_sources"] == 0

        # Protected endpoints reject missing/wrong key
        assert client.get("/sources").status_code == 401
        assert client.get("/sources", headers={"X-API-Key": "wrong"}).status_code == 401

        headers = {"X-API-Key": "super-secret-token-123"}
        h_auth = client.get("/health", headers=headers)
        assert h_auth.status_code == 200
        assert h_auth.json()["authenticated"] is True
        assert client.get("/sources", headers=headers).status_code == 200

        # SSRF guard blocks localhost & metadata IP
        ssrf1 = client.post("/sources/share", json={"url": "http://127.0.0.1:8000/health"}, headers=headers)
        assert ssrf1.status_code == 400
        ssrf2 = client.post("/sources/share", json={"url": "http://169.254.169.254/latest/meta-data"}, headers=headers)
        assert ssrf2.status_code == 400

        # Invalid image upload rejected
        bad_up = client.post(
            "/sources/upload",
            files={"files": ("bad.jpg", b"not-an-image", "image/jpeg")},
            headers=headers,
        )
        assert bad_up.status_code == 400

        # Valid share + /sync endpoint
        ok_share = client.post(
            "/sources/share",
            json={"url": "https://youtube.com/shorts/sec123"},
            headers=headers,
        )
        assert ok_share.status_code == 200
        sid = ok_share.json()["source"]["id"]

        for _ in range(30):
            det = client.get(f"/sources/{sid}", headers=headers).json()
            if det["status"] == "completed":
                break
            time.sleep(0.05)

        sync_res = client.get("/sync", headers=headers)
        assert sync_res.status_code == 200
        synced = sync_res.json()["sources"]
        assert len(synced) == 1
        assert synced[0]["items"][0]["title"] == "Use X-API-Key"
