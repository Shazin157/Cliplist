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


def test_youtube_short_bot_check_fallback(tmp_path: Path, monkeypatch):
    from app import config
    from app.extractors import youtube as yt_mod

    monkeypatch.setattr(config.settings, "data_dir", tmp_path)
    monkeypatch.setattr(config.settings, "gemini_api_key", "fake-gemini-key")

    class BotBlockedYDL:
        def __init__(self, opts):
            self.opts = opts

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def extract_info(self, url, download=False):
            raise RuntimeError("ERROR: [youtube] eeJcKI72qoQ: Sign in to confirm you're not a bot.")

        def download(self, urls):
            raise RuntimeError("bot check")

    monkeypatch.setattr(yt_mod.yt_dlp, "YoutubeDL", BotBlockedYDL)
    monkeypatch.setattr(yt_mod, "fetch_youtube_transcript", lambda vid: "")
    monkeypatch.setattr(
        yt_mod,
        "_fetch_youtube_fallback_metadata",
        lambda vid: {
            "title": "Useful AI Tools Short",
            "creator": "TechChannel",
            "description": "Quick recap",
            "thumbnail_url": "https://i.ytimg.com/vi/eeJcKI72qoQ/hqdefault.jpg",
        },
    )
    monkeypatch.setattr(yt_mod, "_download_thumbnail", lambda url, work_dir: "")

    extracted = yt_mod.extract_youtube("https://youtube.com/shorts/eeJcKI72qoQ?si=test", 77)
    assert extracted.error == ""
    assert extracted.platform == "youtube"
    assert extracted.content_type == "short"
    assert extracted.title == "Useful AI Tools Short"
    assert extracted.creator == "TechChannel"
    assert extracted.remote_video_url == "https://www.youtube.com/watch?v=eeJcKI72qoQ"


def test_gemini_client_includes_remote_video_uri(monkeypatch):
    import asyncio
    from app.ai.gemini_client import extract_with_gemini

    captured_payloads = []

    class FakeResponse:
        status_code = 200
        text = "ok"

        def json(self):
            return {
                "candidates": [
                    {
                        "content": {
                            "parts": [
                                {
                                    "text": '{"title": "Short Ideas", "summary": "From Short", "category": "Tools & Apps", "is_list": true, "tags": ["ai"], "links": [], "items": [{"title": "Tool 1", "details": "Fast", "item_type": "tool"}]}'
                                }
                            ]
                        }
                    }
                ]
            }

    class FakeAsyncClient:
        def __init__(self, *args, **kwargs):
            pass

        async def __aenter__(self):
            return self

        async def __aexit__(self, *args):
            return False

        async def post(self, url, json):
            captured_payloads.append(json)
            return FakeResponse()

    monkeypatch.setattr("app.ai.gemini_client.httpx.AsyncClient", FakeAsyncClient)

    content = ExtractedContent(
        platform="youtube",
        content_type="short",
        title="Useful AI Tools Short",
        remote_video_url="https://www.youtube.com/watch?v=eeJcKI72qoQ",
    )
    result = asyncio.run(
        extract_with_gemini(
            content,
            source_url="https://www.youtube.com/shorts/eeJcKI72qoQ",
            api_key="test-key",
        )
    )
    assert result.title == "Short Ideas"
    assert result.items[0].title == "Tool 1"
    parts = captured_payloads[0]["contents"][0]["parts"]
    assert {"fileData": {"fileUri": "https://www.youtube.com/watch?v=eeJcKI72qoQ"}} in parts


def test_instagram_429_falls_back_to_embed_and_og(tmp_path: Path, monkeypatch):
    from app import config
    from app.extractors import instagram as ig_mod

    monkeypatch.setattr(config.settings, "data_dir", tmp_path)

    class RateLimitedYDL:
        def __init__(self, opts):
            self.opts = opts

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def extract_info(self, url, download=False):
            raise RuntimeError("ERROR: [Instagram] DfUhNZtgsdu: HTTP Error 429: Too Many Requests")

    monkeypatch.setattr(ig_mod.yt_dlp, "YoutubeDL", RateLimitedYDL)
    monkeypatch.setattr(
        ig_mod,
        "_fetch_embed_fallback",
        lambda url, is_reel: {
            "creator": "itsnextwork",
            "caption": "The 7 levels of Claude",
            "image_urls": [
                "https://cdn.example.com/slide1.jpg",
                "https://cdn.example.com/slide2.jpg",
            ],
            "video_urls": ["https://cdn.example.com/slide1.mp4", "https://cdn.example.com/slide2.mp4"],
        },
    )
    monkeypatch.setattr(
        ig_mod,
        "_fetch_og_fallback",
        lambda url: ("NextWork on Instagram", "itsnextwork", "The 7 levels of Claude", ""),
    )

    def fake_download(media_url: str, dest: Path, *, max_bytes: int = 0) -> bool:
        if dest.suffix == ".jpg":
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(b"fake-jpg")
            return True
        return False

    monkeypatch.setattr(ig_mod, "_download_media_file", fake_download)

    extracted = ig_mod.extract_instagram("https://www.instagram.com/p/DfUhNZtgsdu/", 88)
    assert extracted.error == ""
    assert extracted.platform == "instagram"
    assert extracted.content_type == "carousel"
    assert extracted.creator == "itsnextwork"
    assert extracted.description == "The 7 levels of Claude"
    assert len(extracted.image_paths) == 2
    assert extracted.thumbnail_path == "source_88/ig_fb_00.jpg"


def test_prefetched_instagram_bypasses_yt_dlp(tmp_path: Path, monkeypatch):
    import base64
    from app import config, db as db_mod, main as main_mod, worker as worker_mod
    from app.extractors import instagram as ig_mod

    test_db = Database(tmp_path / "prefetch_test.db")
    monkeypatch.setattr(config.settings, "data_dir", tmp_path)
    monkeypatch.setattr(config.settings, "api_token", "")
    monkeypatch.setattr(db_mod, "db", test_db)
    monkeypatch.setattr(main_mod, "db", test_db)
    monkeypatch.setattr(worker_mod, "db", test_db)

    img_buf = io.BytesIO()
    Image.new("RGB", (64, 64), color=(238, 96, 85)).save(img_buf, format="JPEG")
    img_b64 = base64.b64encode(img_buf.getvalue()).decode("ascii")

    embed_html = """
    <html><body>
      <span class="UsernameText">itsnextwork</span>
      <div class="Caption"><a class="CaptionUsername">itsnextwork</a>The 7 levels of Claude</div>
    </body></html>
    """

    def boom_ydl(*args, **kwargs):
        raise AssertionError("yt_dlp should not be called when prefetched payload already succeeded")

    monkeypatch.setattr(ig_mod.yt_dlp, "YoutubeDL", boom_ydl)

    with (
        patch.object(worker_mod.scan_worker, "enqueue") as mock_enqueue,
        TestClient(main_mod.app) as client,
    ):
        res = client.post(
            "/sources/share",
            json={
                "url": "https://www.instagram.com/p/DfUhNZtgsdu/",
                "prefetched": {
                    "embed_html": embed_html,
                    "images_b64": [img_b64],
                },
            },
        )
        assert res.status_code == 200
        sid = res.json()["source"]["id"]
        assert mock_enqueue.call_count == 1

        extracted = ig_mod.extract_instagram("https://www.instagram.com/p/DfUhNZtgsdu/", sid)
        assert extracted.error == ""
        assert extracted.creator == "itsnextwork"
        assert extracted.description == "The 7 levels of Claude"
        assert len(extracted.image_paths) == 1
        assert extracted.thumbnail_path.endswith("ig_pre_00.jpg")

        # Mark failed and verify re-sharing re-queues instead of short-circuiting
        test_db.set_source_status(sid, "failed", "old 429 error")
        res2 = client.post(
            "/sources/share",
            json={"url": "https://www.instagram.com/p/DfUhNZtgsdu/"},
        )
        assert res2.status_code == 200
        assert res2.json()["deduplicated"] is False
        assert mock_enqueue.call_count == 2


def test_youtube_community_post_extraction_and_404(tmp_path: Path, monkeypatch):
    import json
    from app import config
    from app.extractors import youtube as yt_mod

    monkeypatch.setattr(config.settings, "data_dir", tmp_path)

    def boom_ydl(*args, **kwargs):
        raise AssertionError("yt_dlp should not be invoked for YouTube community post URLs")

    monkeypatch.setattr(yt_mod.yt_dlp, "YoutubeDL", boom_ydl)

    fake_initial_data = {
        "contents": {
            "backstagePostRenderer": {
                "authorText": {"runs": [{"text": "Marques Brownlee"}]},
                "contentText": {
                    "runs": [
                        {"text": "Vote here: "},
                        {
                            "text": "vote.mkbhd.com...",
                            "navigationEndpoint": {
                                "urlEndpoint": {"url": "https://www.youtube.com/redirect?q=https%3A%2F%2Fvote.mkbhd.com"}
                            },
                        },
                    ]
                },
                "backstageAttachment": {
                    "backstageImageRenderer": {
                        "image": {"thumbnails": [{"url": "https://img.example.com/post.jpg"}]}
                    }
                },
            }
        }
    }
    fake_html = f"<html><script>var ytInitialData = {json.dumps(fake_initial_data)};</script></html>"

    img_buf = io.BytesIO()
    Image.new("RGB", (32, 32), color=(37, 99, 235)).save(img_buf, format="JPEG")
    img_bytes = img_buf.getvalue()

    class FakeResp:
        def __init__(self, status_code=200, text="", content=b""):
            self.status_code = status_code
            self.text = text
            self.content = content

    class FakeClient:
        def __init__(self, *args, **kwargs):
            pass

        def __enter__(self):
            return self

        def __exit__(self, *args):
            return False

        def get(self, url):
            if "404post" in url:
                return FakeResp(status_code=404, text="<title>404 Not Found</title>")
            if "img.example.com" in url:
                return FakeResp(status_code=200, content=img_bytes)
            return FakeResp(status_code=200, text=fake_html)

    monkeypatch.setattr(yt_mod.httpx, "Client", FakeClient)

    ok_post = yt_mod.extract_youtube("https://www.youtube.com/post/UgkxX6gkDxQ0KRucvyG7NLui0LhjHp0CLlfZ", 101)
    assert ok_post.error == ""
    assert ok_post.content_type == "post"
    assert ok_post.creator == "Marques Brownlee"
    assert "https://vote.mkbhd.com" in ok_post.description
    assert len(ok_post.image_paths) == 1
    assert ok_post.thumbnail_path.endswith("yt_post_00.jpg")

    missing_post = yt_mod.extract_youtube("https://www.youtube.com/post/404post", 102)
    assert "404" in missing_post.error
    assert "screenshots" in missing_post.error.lower()
