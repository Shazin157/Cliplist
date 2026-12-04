import hmac
import ipaddress
import socket
import time
from collections import defaultdict, deque
from typing import Optional
from urllib.parse import urlparse

from fastapi import Header, HTTPException, Request

from app.config import settings


_rate_buckets: dict[str, deque[float]] = defaultdict(deque)


def _extract_token(x_api_key: Optional[str], authorization: Optional[str]) -> str:
    if x_api_key:
        return x_api_key.strip()
    if authorization and authorization.lower().startswith("bearer "):
        return authorization[7:].strip()
    return ""


def is_authorized(x_api_key: Optional[str] = None, authorization: Optional[str] = None) -> bool:
    configured = settings.api_token.strip()
    if not configured:
        return True
    provided = _extract_token(x_api_key, authorization)
    if not provided:
        return False
    return hmac.compare_digest(provided, configured)


def verify_api_key(
    x_api_key: Optional[str] = Header(default=None, alias="X-API-Key"),
    authorization: Optional[str] = Header(default=None, alias="Authorization"),
) -> None:
    if not is_authorized(x_api_key, authorization):
        raise HTTPException(status_code=401, detail="Invalid or missing API key")


def enforce_rate_limit(request: Request, limit_per_minute: int = 30) -> None:
    ip = request.client.host if request.client else "unknown"
    now = time.monotonic()
    bucket = _rate_buckets[ip]
    while bucket and now - bucket[0] > 60.0:
        bucket.popleft()
    if len(bucket) >= limit_per_minute:
        raise HTTPException(status_code=429, detail="Rate limit exceeded; please wait a moment")
    bucket.append(now)


def _is_forbidden_ip(ip_str: str) -> bool:
    try:
        ip = ipaddress.ip_address(ip_str)
    except ValueError:
        return False
    return (
        ip.is_private
        or ip.is_loopback
        or ip.is_link_local
        or ip.is_multicast
        or ip.is_reserved
        or ip.is_unspecified
    )


def validate_public_http_url(url: str) -> None:
    """Prevent SSRF by ensuring submitted URLs target public http(s) hosts."""
    parsed = urlparse(url)
    if parsed.scheme.lower() not in ("http", "https"):
        raise HTTPException(status_code=400, detail="Only http:// and https:// URLs are allowed")

    host = (parsed.hostname or "").strip().lower()
    if not host:
        raise HTTPException(status_code=400, detail="URL is missing a hostname")

    if host in ("localhost", "localhost.localdomain") or host.endswith(".local") or host.endswith(".internal"):
        raise HTTPException(status_code=400, detail="Local or internal hostnames are not allowed")

    if _is_forbidden_ip(host):
        raise HTTPException(status_code=400, detail="Private or internal IP addresses are not allowed")

    # Best-effort DNS check (skip failure if offline so offline tests/queued error handling work cleanly)
    try:
        infos = socket.getaddrinfo(host, None, proto=socket.IPPROTO_TCP)
        for info in infos:
            addr = info[4][0]
            if _is_forbidden_ip(addr):
                raise HTTPException(status_code=400, detail="URL resolves to a private/internal IP address")
    except HTTPException:
        raise
    except socket.gaierror:
        pass
