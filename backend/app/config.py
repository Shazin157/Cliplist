from pathlib import Path
from pydantic_settings import BaseSettings, SettingsConfigDict


BASE_DIR = Path(__file__).resolve().parent.parent


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=str(BASE_DIR / ".env"),
        env_file_encoding="utf-8",
        extra="ignore",
    )

    app_name: str = "ClipList API"
    data_dir: Path = BASE_DIR / "data"
    gemini_api_key: str = ""
    gemini_model: str = "gemini-2.5-flash"

    # hybrid | gemini | local
    ai_mode: str = "hybrid"

    ollama_base_url: str = "http://127.0.0.1:11434"
    ollama_model: str = "qwen3.5:4b"
    ollama_text_model: str = "qwen3.5:4b"

    instagram_cookies_file: str = ""
    max_frames: int = 12

    # Security & Deployment
    api_token: str = ""
    allowed_origins: str = "*"
    max_upload_bytes: int = 10 * 1024 * 1024
    cloud_mode: bool = False

    host: str = "0.0.0.0"
    port: int = 8000

    @property
    def db_path(self) -> Path:
        return self.data_dir / "ideas.db"

    @property
    def media_dir(self) -> Path:
        return self.data_dir / "media"

    def ensure_dirs(self) -> None:
        self.data_dir.mkdir(parents=True, exist_ok=True)
        self.media_dir.mkdir(parents=True, exist_ok=True)


settings = Settings()
settings.ensure_dirs()
