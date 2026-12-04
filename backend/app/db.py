import json
import sqlite3
from contextlib import contextmanager
from datetime import datetime, timezone
from pathlib import Path
from typing import Iterator, Optional

from app.config import settings
from app.schemas import (
    ExtractedLinkSchema,
    ExtractionResult,
    IdeaItemCreate,
    IdeaItemOut,
    IdeaItemPatch,
    SourceDetailOut,
    SourceSummaryOut,
)


def utc_now_iso() -> str:
    return datetime.now(timezone.utc).isoformat()


class Database:
    def __init__(self, db_path: Optional[Path] = None) -> None:
        self.db_path = db_path or settings.db_path
        self.db_path.parent.mkdir(parents=True, exist_ok=True)
        self.init_schema()

    @contextmanager
    def connect(self) -> Iterator[sqlite3.Connection]:
        conn = sqlite3.connect(str(self.db_path), timeout=30.0, check_same_thread=False)
        conn.row_factory = sqlite3.Row
        conn.execute("PRAGMA foreign_keys = ON;")
        conn.execute("PRAGMA journal_mode = WAL;")
        try:
            yield conn
            conn.commit()
        except Exception:
            conn.rollback()
            raise
        finally:
            conn.close()

    def init_schema(self) -> None:
        with self.connect() as conn:
            conn.executescript(
                """
                CREATE TABLE IF NOT EXISTS sources (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    url TEXT NOT NULL,
                    normalized_url TEXT NOT NULL UNIQUE,
                    platform TEXT NOT NULL,
                    content_type TEXT NOT NULL DEFAULT 'unknown',
                    title TEXT NOT NULL DEFAULT '',
                    creator TEXT NOT NULL DEFAULT '',
                    thumbnail_path TEXT NOT NULL DEFAULT '',
                    summary TEXT NOT NULL DEFAULT '',
                    category TEXT NOT NULL DEFAULT 'Other',
                    is_list INTEGER NOT NULL DEFAULT 1,
                    links_json TEXT NOT NULL DEFAULT '[]',
                    raw_caption TEXT NOT NULL DEFAULT '',
                    raw_transcript TEXT NOT NULL DEFAULT '',
                    user_notes TEXT NOT NULL DEFAULT '',
                    status TEXT NOT NULL DEFAULT 'queued',
                    error_message TEXT NOT NULL DEFAULT '',
                    ai_provider TEXT NOT NULL DEFAULT '',
                    ai_mode_override TEXT DEFAULT NULL,
                    media_files_json TEXT NOT NULL DEFAULT '[]',
                    created_at TEXT NOT NULL,
                    updated_at TEXT NOT NULL
                );

                CREATE TABLE IF NOT EXISTS idea_items (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    source_id INTEGER NOT NULL REFERENCES sources(id) ON DELETE CASCADE,
                    title TEXT NOT NULL,
                    details TEXT NOT NULL DEFAULT '',
                    item_type TEXT NOT NULL DEFAULT 'idea',
                    group_name TEXT NOT NULL DEFAULT '',
                    url TEXT NOT NULL DEFAULT '',
                    position INTEGER NOT NULL DEFAULT 0,
                    is_checked INTEGER NOT NULL DEFAULT 0,
                    user_notes TEXT NOT NULL DEFAULT '',
                    created_at TEXT NOT NULL
                );

                CREATE INDEX IF NOT EXISTS idx_idea_items_source_id ON idea_items(source_id);
                CREATE INDEX IF NOT EXISTS idx_sources_status ON sources(status);
                CREATE INDEX IF NOT EXISTS idx_sources_category ON sources(category);

                CREATE TABLE IF NOT EXISTS tags (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    name TEXT NOT NULL UNIQUE
                );

                CREATE TABLE IF NOT EXISTS source_tags (
                    source_id INTEGER NOT NULL REFERENCES sources(id) ON DELETE CASCADE,
                    tag_id INTEGER NOT NULL REFERENCES tags(id) ON DELETE CASCADE,
                    PRIMARY KEY (source_id, tag_id)
                );

                CREATE VIRTUAL TABLE IF NOT EXISTS sources_fts USING fts5(
                    source_id UNINDEXED,
                    title,
                    summary,
                    category,
                    creator,
                    raw_caption,
                    items_text,
                    tags_text
                );
                """
            )
            self._migrate_columns(conn)

    def _migrate_columns(self, conn: sqlite3.Connection) -> None:
        src_cols = {r["name"] for r in conn.execute("PRAGMA table_info(sources)").fetchall()}
        if "is_list" not in src_cols:
            conn.execute("ALTER TABLE sources ADD COLUMN is_list INTEGER NOT NULL DEFAULT 1")
        if "links_json" not in src_cols:
            conn.execute("ALTER TABLE sources ADD COLUMN links_json TEXT NOT NULL DEFAULT '[]'")

        item_cols = {r["name"] for r in conn.execute("PRAGMA table_info(idea_items)").fetchall()}
        if "group_name" not in item_cols:
            conn.execute("ALTER TABLE idea_items ADD COLUMN group_name TEXT NOT NULL DEFAULT ''")
        if "url" not in item_cols:
            conn.execute("ALTER TABLE idea_items ADD COLUMN url TEXT NOT NULL DEFAULT ''")

    def _rebuild_fts_for_source(self, conn: sqlite3.Connection, source_id: int) -> None:
        conn.execute("DELETE FROM sources_fts WHERE source_id = ?", (source_id,))
        src = conn.execute("SELECT * FROM sources WHERE id = ?", (source_id,)).fetchone()
        if not src:
            return
        items = conn.execute(
            "SELECT title, details, group_name, url, user_notes FROM idea_items WHERE source_id = ? ORDER BY position ASC, id ASC",
            (source_id,),
        ).fetchall()
        tags = conn.execute(
            """
            SELECT t.name FROM tags t
            JOIN source_tags st ON st.tag_id = t.id
            WHERE st.source_id = ?
            """,
            (source_id,),
        ).fetchall()
        links = json.loads(src["links_json"] or "[]")
        links_text = " ".join(f"{l.get('label', '')} {l.get('url', '')}" for l in links if isinstance(l, dict))
        items_text = " ".join(
            f"{r['group_name']} {r['title']} {r['details']} {r['url']} {r['user_notes']}" for r in items
        ) + f" {links_text}"
        tags_text = " ".join(r["name"] for r in tags)
        conn.execute(
            """
            INSERT INTO sources_fts (source_id, title, summary, category, creator, raw_caption, items_text, tags_text)
            VALUES (?, ?, ?, ?, ?, ?, ?, ?)
            """,
            (
                source_id,
                src["title"],
                src["summary"],
                src["category"],
                src["creator"],
                src["raw_caption"],
                items_text,
                tags_text,
            ),
        )

    def _thumbnail_url(self, thumbnail_path: str) -> str:
        if not thumbnail_path:
            return ""
        rel = thumbnail_path.replace("\\", "/").lstrip("/")
        if rel.startswith("http://") or rel.startswith("https://"):
            return rel
        return f"/media/{rel}"

    def _row_to_summary(self, conn: sqlite3.Connection, row: sqlite3.Row) -> SourceSummaryOut:
        counts = conn.execute(
            """
            SELECT
                COUNT(*) AS total,
                COALESCE(SUM(CASE WHEN is_checked = 1 THEN 1 ELSE 0 END), 0) AS checked
            FROM idea_items WHERE source_id = ?
            """,
            (row["id"],),
        ).fetchone()
        tag_rows = conn.execute(
            """
            SELECT t.name FROM tags t
            JOIN source_tags st ON st.tag_id = t.id
            WHERE st.source_id = ?
            ORDER BY t.name ASC
            """,
            (row["id"],),
        ).fetchall()
        return SourceSummaryOut(
            id=row["id"],
            url=row["url"],
            normalized_url=row["normalized_url"],
            platform=row["platform"],
            content_type=row["content_type"],
            title=row["title"] or row["normalized_url"],
            creator=row["creator"],
            thumbnail_url=self._thumbnail_url(row["thumbnail_path"]),
            summary=row["summary"],
            category=row["category"],
            is_list=bool(row["is_list"]) if "is_list" in row.keys() else True,
            status=row["status"],
            error_message=row["error_message"],
            ai_provider=row["ai_provider"],
            item_count=counts["total"] if counts else 0,
            checked_count=counts["checked"] if counts else 0,
            tags=[r["name"] for r in tag_rows],
            created_at=row["created_at"],
            updated_at=row["updated_at"],
        )

    def _row_to_item(self, row: sqlite3.Row) -> IdeaItemOut:
        keys = row.keys()
        return IdeaItemOut(
            id=row["id"],
            source_id=row["source_id"],
            title=row["title"],
            details=row["details"],
            item_type=row["item_type"],
            group_name=row["group_name"] if "group_name" in keys else "",
            url=row["url"] if "url" in keys else "",
            position=row["position"],
            is_checked=bool(row["is_checked"]),
            user_notes=row["user_notes"],
            created_at=row["created_at"],
        )

    def get_source_by_normalized_url(self, normalized_url: str) -> Optional[SourceSummaryOut]:
        with self.connect() as conn:
            row = conn.execute(
                "SELECT * FROM sources WHERE normalized_url = ?", (normalized_url,)
            ).fetchone()
            return self._row_to_summary(conn, row) if row else None

    def create_source(
        self,
        *,
        url: str,
        normalized_url: str,
        platform: str,
        content_type: str = "unknown",
        user_notes: str = "",
        ai_mode_override: Optional[str] = None,
        media_files: Optional[list[str]] = None,
        thumbnail_path: str = "",
        title: str = "",
    ) -> SourceSummaryOut:
        now = utc_now_iso()
        with self.connect() as conn:
            cur = conn.execute(
                """
                INSERT INTO sources (
                    url, normalized_url, platform, content_type, title,
                    thumbnail_path, user_notes, status, ai_mode_override,
                    media_files_json, created_at, updated_at
                )
                VALUES (?, ?, ?, ?, ?, ?, ?, 'queued', ?, ?, ?, ?)
                """,
                (
                    url,
                    normalized_url,
                    platform,
                    content_type,
                    title,
                    thumbnail_path,
                    user_notes,
                    ai_mode_override,
                    json.dumps(media_files or []),
                    now,
                    now,
                ),
            )
            source_id = cur.lastrowid
            self._rebuild_fts_for_source(conn, source_id)
            row = conn.execute("SELECT * FROM sources WHERE id = ?", (source_id,)).fetchone()
            return self._row_to_summary(conn, row)

    def get_source_raw(self, source_id: int) -> Optional[dict]:
        with self.connect() as conn:
            row = conn.execute("SELECT * FROM sources WHERE id = ?", (source_id,)).fetchone()
            if not row:
                return None
            d = dict(row)
            d["media_files"] = json.loads(d.get("media_files_json") or "[]")
            return d

    def set_source_status(
        self,
        source_id: int,
        status: str,
        error_message: str = "",
        ai_mode_override: Optional[str] = None,
    ) -> None:
        now = utc_now_iso()
        with self.connect() as conn:
            if ai_mode_override is not None:
                conn.execute(
                    """
                    UPDATE sources
                    SET status = ?, error_message = ?, ai_mode_override = ?, updated_at = ?
                    WHERE id = ?
                    """,
                    (status, error_message, ai_mode_override, now, source_id),
                )
            else:
                conn.execute(
                    """
                    UPDATE sources
                    SET status = ?, error_message = ?, updated_at = ?
                    WHERE id = ?
                    """,
                    (status, error_message, now, source_id),
                )

    def save_extraction_result(
        self,
        source_id: int,
        *,
        content_type: str,
        creator: str,
        thumbnail_path: str,
        raw_caption: str,
        raw_transcript: str,
        ai_provider: str,
        result: ExtractionResult,
    ) -> None:
        now = utc_now_iso()
        with self.connect() as conn:
            existing = conn.execute("SELECT title FROM sources WHERE id = ?", (source_id,)).fetchone()
            final_title = result.title.strip() or (existing["title"] if existing else "") or "Saved Idea"
            links_json = json.dumps([l.model_dump() for l in result.links])
            conn.execute(
                """
                UPDATE sources
                SET content_type = ?,
                    title = ?,
                    creator = ?,
                    thumbnail_path = CASE WHEN ? != '' THEN ? ELSE thumbnail_path END,
                    summary = ?,
                    category = ?,
                    is_list = ?,
                    links_json = ?,
                    raw_caption = ?,
                    raw_transcript = ?,
                    status = 'completed',
                    error_message = '',
                    ai_provider = ?,
                    updated_at = ?
                WHERE id = ?
                """,
                (
                    content_type,
                    final_title,
                    creator,
                    thumbnail_path,
                    thumbnail_path,
                    result.summary.strip(),
                    result.category.strip() or "Other",
                    int(result.is_list),
                    links_json,
                    raw_caption,
                    raw_transcript,
                    ai_provider,
                    now,
                    source_id,
                ),
            )

            conn.execute("DELETE FROM idea_items WHERE source_id = ?", (source_id,))
            for idx, item in enumerate(result.items):
                conn.execute(
                    """
                    INSERT INTO idea_items (source_id, title, details, item_type, group_name, url, position, is_checked, user_notes, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 0, '', ?)
                    """,
                    (
                        source_id,
                        item.title.strip(),
                        item.details.strip(),
                        item.item_type.strip() or "idea",
                        item.group_name.strip(),
                        item.url.strip(),
                        idx,
                        now,
                    ),
                )

            conn.execute("DELETE FROM source_tags WHERE source_id = ?", (source_id,))
            seen_tags: set[str] = set()
            for raw_tag in result.tags:
                tag = raw_tag.strip().lower().lstrip("#")
                if not tag or tag in seen_tags:
                    continue
                seen_tags.add(tag)
                conn.execute("INSERT OR IGNORE INTO tags (name) VALUES (?)", (tag,))
                tag_row = conn.execute("SELECT id FROM tags WHERE name = ?", (tag,)).fetchone()
                if tag_row:
                    conn.execute(
                        "INSERT OR IGNORE INTO source_tags (source_id, tag_id) VALUES (?, ?)",
                        (source_id, tag_row["id"]),
                    )

            self._rebuild_fts_for_source(conn, source_id)

    def list_sources(
        self,
        *,
        q: str = "",
        category: str = "",
        platform: str = "",
        status: str = "",
        tag: str = "",
        limit: int = 100,
        offset: int = 0,
    ) -> list[SourceSummaryOut]:
        with self.connect() as conn:
            joins: list[str] = []
            wheres: list[str] = []
            params: list[object] = []

            if q.strip():
                tokens = [t.strip().replace('"', "") for t in q.strip().split() if t.strip()]
                if tokens:
                    fts_query = " ".join(f'"{t}"*' for t in tokens)
                    joins.append("JOIN sources_fts f ON f.source_id = s.id")
                    wheres.append("sources_fts MATCH ?")
                    params.append(fts_query)

            if category.strip() and category.lower() != "all":
                wheres.append("s.category = ?")
                params.append(category.strip())

            if platform.strip() and platform.lower() != "all":
                wheres.append("s.platform = ?")
                params.append(platform.strip().lower())

            if status.strip() and status.lower() != "all":
                wheres.append("s.status = ?")
                params.append(status.strip().lower())

            if tag.strip():
                joins.append("JOIN source_tags st ON st.source_id = s.id JOIN tags t ON t.id = st.tag_id")
                wheres.append("t.name = ?")
                params.append(tag.strip().lower().lstrip("#"))

            where_sql = f"WHERE {' AND '.join(wheres)}" if wheres else ""
            join_sql = " ".join(joins)
            sql = f"""
                SELECT DISTINCT s.*
                FROM sources s
                {join_sql}
                {where_sql}
                ORDER BY s.created_at DESC
                LIMIT ? OFFSET ?
            """
            params.extend([limit, offset])
            rows = conn.execute(sql, params).fetchall()
            return [self._row_to_summary(conn, row) for row in rows]

    def get_source_detail(self, source_id: int) -> Optional[SourceDetailOut]:
        with self.connect() as conn:
            row = conn.execute("SELECT * FROM sources WHERE id = ?", (source_id,)).fetchone()
            if not row:
                return None
            summary = self._row_to_summary(conn, row)
            item_rows = conn.execute(
                "SELECT * FROM idea_items WHERE source_id = ? ORDER BY position ASC, id ASC",
                (source_id,),
            ).fetchall()
            raw_links = json.loads(row["links_json"] or "[]") if "links_json" in row.keys() else []
            links = [
                ExtractedLinkSchema(label=str(l.get("label") or ""), url=str(l.get("url") or ""))
                for l in raw_links
                if isinstance(l, dict) and l.get("url")
            ]
            return SourceDetailOut(
                **summary.model_dump(),
                raw_caption=row["raw_caption"],
                raw_transcript=row["raw_transcript"],
                user_notes=row["user_notes"],
                links=links,
                items=[self._row_to_item(r) for r in item_rows],
            )

    def add_item(self, source_id: int, payload: IdeaItemCreate) -> Optional[IdeaItemOut]:
        now = utc_now_iso()
        with self.connect() as conn:
            exists = conn.execute("SELECT id FROM sources WHERE id = ?", (source_id,)).fetchone()
            if not exists:
                return None
            pos_row = conn.execute(
                "SELECT COALESCE(MAX(position), -1) + 1 AS next_pos FROM idea_items WHERE source_id = ?",
                (source_id,),
            ).fetchone()
            next_pos = pos_row["next_pos"] if pos_row else 0
            cur = conn.execute(
                """
                INSERT INTO idea_items (source_id, title, details, item_type, group_name, url, position, is_checked, user_notes, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 0, '', ?)
                """,
                (
                    source_id,
                    payload.title.strip(),
                    payload.details.strip(),
                    payload.item_type,
                    payload.group_name.strip(),
                    payload.url.strip(),
                    next_pos,
                    now,
                ),
            )
            conn.execute("UPDATE sources SET updated_at = ? WHERE id = ?", (now, source_id))
            self._rebuild_fts_for_source(conn, source_id)
            row = conn.execute("SELECT * FROM idea_items WHERE id = ?", (cur.lastrowid,)).fetchone()
            return self._row_to_item(row)

    def patch_item(self, item_id: int, payload: IdeaItemPatch) -> Optional[IdeaItemOut]:
        now = utc_now_iso()
        with self.connect() as conn:
            row = conn.execute("SELECT * FROM idea_items WHERE id = ?", (item_id,)).fetchone()
            if not row:
                return None
            title = payload.title.strip() if payload.title is not None else row["title"]
            details = payload.details.strip() if payload.details is not None else row["details"]
            item_type = payload.item_type if payload.item_type is not None else row["item_type"]
            group_name = payload.group_name.strip() if payload.group_name is not None else row["group_name"]
            url = payload.url.strip() if payload.url is not None else row["url"]
            is_checked = int(payload.is_checked) if payload.is_checked is not None else row["is_checked"]
            user_notes = payload.user_notes.strip() if payload.user_notes is not None else row["user_notes"]

            conn.execute(
                """
                UPDATE idea_items
                SET title = ?, details = ?, item_type = ?, group_name = ?, url = ?, is_checked = ?, user_notes = ?
                WHERE id = ?
                """,
                (title, details, item_type, group_name, url, is_checked, user_notes, item_id),
            )
            conn.execute("UPDATE sources SET updated_at = ? WHERE id = ?", (now, row["source_id"]))
            self._rebuild_fts_for_source(conn, row["source_id"])
            updated = conn.execute("SELECT * FROM idea_items WHERE id = ?", (item_id,)).fetchone()
            return self._row_to_item(updated)

    def delete_item(self, item_id: int) -> bool:
        now = utc_now_iso()
        with self.connect() as conn:
            row = conn.execute("SELECT source_id FROM idea_items WHERE id = ?", (item_id,)).fetchone()
            if not row:
                return False
            conn.execute("DELETE FROM idea_items WHERE id = ?", (item_id,))
            conn.execute("UPDATE sources SET updated_at = ? WHERE id = ?", (now, row["source_id"]))
            self._rebuild_fts_for_source(conn, row["source_id"])
            return True

    def delete_source(self, source_id: int) -> bool:
        with self.connect() as conn:
            row = conn.execute("SELECT id FROM sources WHERE id = ?", (source_id,)).fetchone()
            if not row:
                return False
            conn.execute("DELETE FROM sources_fts WHERE source_id = ?", (source_id,))
            conn.execute("DELETE FROM sources WHERE id = ?", (source_id,))
            return True

    def get_counts(self) -> tuple[int, int]:
        with self.connect() as conn:
            s = conn.execute("SELECT COUNT(*) AS c FROM sources").fetchone()["c"]
            i = conn.execute("SELECT COUNT(*) AS c FROM idea_items").fetchone()["c"]
            return int(s), int(i)

    def list_incomplete_source_ids(self) -> list[int]:
        with self.connect() as conn:
            rows = conn.execute(
                "SELECT id FROM sources WHERE status IN ('queued', 'processing') ORDER BY id ASC"
            ).fetchall()
            return [int(r["id"]) for r in rows]

    def get_all_sources_detail(self, since: Optional[str] = None) -> list[SourceDetailOut]:
        with self.connect() as conn:
            if since and since.strip():
                rows = conn.execute(
                    "SELECT * FROM sources WHERE updated_at >= ? ORDER BY created_at DESC",
                    (since.strip(),),
                ).fetchall()
            else:
                rows = conn.execute("SELECT * FROM sources ORDER BY created_at DESC").fetchall()

            details: list[SourceDetailOut] = []
            for row in rows:
                summary = self._row_to_summary(conn, row)
                item_rows = conn.execute(
                    "SELECT * FROM idea_items WHERE source_id = ? ORDER BY position ASC, id ASC",
                    (row["id"],),
                ).fetchall()
                raw_links = json.loads(row["links_json"] or "[]") if "links_json" in row.keys() else []
                links = [
                    ExtractedLinkSchema(label=str(l.get("label") or ""), url=str(l.get("url") or ""))
                    for l in raw_links
                    if isinstance(l, dict) and l.get("url")
                ]
                details.append(
                    SourceDetailOut(
                        **summary.model_dump(),
                        raw_caption=row["raw_caption"],
                        raw_transcript=row["raw_transcript"],
                        user_notes=row["user_notes"],
                        links=links,
                        items=[self._row_to_item(r) for r in item_rows],
                    )
                )
            return details


db = Database()
