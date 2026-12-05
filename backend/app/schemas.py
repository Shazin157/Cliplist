from typing import Literal, Optional
from pydantic import BaseModel, Field


CATEGORIES = [
    "Places & Travel",
    "Food & Recipes",
    "Tools & Apps",
    "Books & Media",
    "Business & Content",
    "Fitness & Health",
    "Shopping",
    "How-To & Tips",
    "Other",
]

ITEM_TYPES = [
    "place",
    "tool",
    "recipe",
    "book",
    "idea",
    "tip",
    "product",
    "other",
]


class ExtractedLinkSchema(BaseModel):
    label: str = Field(default="", max_length=200)
    url: str = Field(..., min_length=3, max_length=2048)


class ExtractedItemSchema(BaseModel):
    title: str = Field(..., min_length=1, max_length=200)
    details: str = Field(default="", max_length=1000)
    item_type: str = Field(default="idea")
    group_name: str = Field(default="", max_length=120)
    url: str = Field(default="", max_length=2048)


class ExtractionResult(BaseModel):
    title: str = Field(default="", max_length=250)
    summary: str = Field(default="", max_length=1500)
    category: str = Field(default="Other")
    is_list: bool = Field(default=True)
    tags: list[str] = Field(default_factory=list)
    links: list[ExtractedLinkSchema] = Field(default_factory=list)
    items: list[ExtractedItemSchema] = Field(default_factory=list)


class PrefetchedMediaSchema(BaseModel):
    embed_html: str = Field(default="", max_length=1_500_000)
    title: str = Field(default="", max_length=500)
    creator: str = Field(default="", max_length=200)
    caption: str = Field(default="", max_length=10_000)
    images_b64: list[str] = Field(default_factory=list, max_length=12)


class ShareUrlRequest(BaseModel):
    url: str = Field(..., min_length=4, max_length=2048)
    notes: str = Field(default="", max_length=2000)
    ai_mode: Optional[Literal["hybrid", "gemini", "local"]] = None
    prefetched: Optional[PrefetchedMediaSchema] = None


class RescanRequest(BaseModel):
    ai_mode: Optional[Literal["hybrid", "gemini", "local"]] = None
    prefetched: Optional[PrefetchedMediaSchema] = None


class IdeaItemOut(BaseModel):
    id: int
    source_id: int
    title: str
    details: str
    item_type: str
    group_name: str
    url: str
    position: int
    is_checked: bool
    user_notes: str
    created_at: str


class IdeaItemCreate(BaseModel):
    title: str = Field(..., min_length=1, max_length=200)
    details: str = Field(default="", max_length=1000)
    item_type: str = Field(default="idea")
    group_name: str = Field(default="", max_length=120)
    url: str = Field(default="", max_length=2048)


class IdeaItemPatch(BaseModel):
    title: Optional[str] = Field(default=None, min_length=1, max_length=200)
    details: Optional[str] = Field(default=None, max_length=1000)
    item_type: Optional[str] = None
    group_name: Optional[str] = Field(default=None, max_length=120)
    url: Optional[str] = Field(default=None, max_length=2048)
    is_checked: Optional[bool] = None
    user_notes: Optional[str] = Field(default=None, max_length=1000)


class SourceSummaryOut(BaseModel):
    id: int
    url: str
    normalized_url: str
    platform: str
    content_type: str
    title: str
    creator: str
    thumbnail_url: str
    summary: str
    category: str
    is_list: bool
    status: str
    error_message: str
    ai_provider: str
    item_count: int
    checked_count: int
    tags: list[str]
    created_at: str
    updated_at: str


class SourceDetailOut(SourceSummaryOut):
    raw_caption: str
    raw_transcript: str
    user_notes: str
    links: list[ExtractedLinkSchema]
    items: list[IdeaItemOut]


class ShareResponse(BaseModel):
    source: SourceSummaryOut
    deduplicated: bool = False
    message: str


class HealthOut(BaseModel):
    status: str
    auth_required: bool = False
    authenticated: bool = True
    cloud_mode: bool = False
    active_ai_mode: str = "hybrid"
    gemini_configured: bool = False
    ollama_reachable: bool = False
    ollama_models: list[str] = Field(default_factory=list)
    total_sources: int = 0
    total_items: int = 0


class SyncOut(BaseModel):
    sources: list[SourceDetailOut]
    server_time: str
