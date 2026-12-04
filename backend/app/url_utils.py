import re
from urllib.parse import parse_qsl, urlencode, urlparse, urlunparse


URL_REGEX = re.compile(r"https?://[^\s<>\"']+", re.IGNORECASE)

STRIP_QUERY_PARAMS = {
    "igsh",
    "igshid",
    "si",
    "feature",
    "utm_source",
    "utm_medium",
    "utm_campaign",
    "utm_term",
    "utm_content",
    "fbclid",
    "gclid",
    "pp",
    "ab_channel",
}


def extract_first_url(text: str) -> str:
    """Extract the first http(s) URL from shared text (e.g. YouTube/Instagram share sheets)."""
    match = URL_REGEX.search(text.strip())
    if not match:
        return text.strip()
    return match.group(0).rstrip(".,);]")


def detect_platform(url: str) -> str:
    host = urlparse(url).netloc.lower()
    if any(d in host for d in ("youtube.com", "youtu.be", "youtube-nocookie.com")):
        return "youtube"
    if any(d in host for d in ("instagram.com", "instagr.am")):
        return "instagram"
    return "manual"


def normalize_url(raw_url: str) -> tuple[str, str]:
    """Return (normalized_url, platform) with tracking parameters removed."""
    cleaned = extract_first_url(raw_url)
    parsed = urlparse(cleaned)
    if not parsed.scheme:
        cleaned = f"https://{cleaned}"
        parsed = urlparse(cleaned)

    host = parsed.netloc.lower()
    if host.startswith("www."):
        host = host[4:]
    if host.startswith("m."):
        host = host[2:]

    platform = detect_platform(cleaned)
    path = parsed.path.rstrip("/") or "/"

    # Canonicalize youtu.be/<id> -> youtube.com/watch?v=<id>
    if host == "youtu.be" and len(path) > 1:
        video_id = path.lstrip("/").split("/")[0]
        return f"https://www.youtube.com/watch?v={video_id}", "youtube"

    # Canonicalize youtube.com/shorts/<id>
    if platform == "youtube":
        if path.startswith("/shorts/"):
            video_id = path.split("/")[2] if len(path.split("/")) > 2 else ""
            if video_id:
                return f"https://www.youtube.com/shorts/{video_id}", "youtube"
        kept_params = [
            (k, v)
            for k, v in parse_qsl(parsed.query, keep_blank_values=False)
            if k.lower() not in STRIP_QUERY_PARAMS
        ]
        # Keep only v and list for youtube.com/watch
        if path == "/watch":
            kept_params = [(k, v) for k, v in kept_params if k in ("v", "list")]
        query = urlencode(kept_params)
        return urlunparse(("https", "www.youtube.com", path, "", query, "")), "youtube"

    if platform == "instagram":
        # Normalize /reel/<id>/, /p/<id>/, /tv/<id>/
        parts = [p for p in path.split("/") if p]
        if len(parts) >= 2 and parts[0] in ("reel", "reels", "p", "tv"):
            kind = "reel" if parts[0] == "reels" else parts[0]
            return f"https://www.instagram.com/{kind}/{parts[1]}/", "instagram"
        kept_params = [
            (k, v)
            for k, v in parse_qsl(parsed.query, keep_blank_values=False)
            if k.lower() not in STRIP_QUERY_PARAMS
        ]
        query = urlencode(kept_params)
        return urlunparse(("https", "www.instagram.com", path + "/", "", query, "")), "instagram"

    kept_params = [
        (k, v)
        for k, v in parse_qsl(parsed.query, keep_blank_values=False)
        if k.lower() not in STRIP_QUERY_PARAMS
    ]
    return urlunparse((parsed.scheme.lower(), parsed.netloc.lower(), path, "", urlencode(kept_params), "")), platform
