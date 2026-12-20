const R2_DOWNLOADS = {
  "/downloads/ClipList.apk": {
    key: "ClipList.apk",
    upstreamUrl: "https://raw.githubusercontent.com/Shazin157/Cliplist/main/website/downloads/ClipList.apk",
    contentType: "application/vnd.android.package-archive",
    filename: "ClipList.apk",
    cacheControl: "public, max-age=3600",
  },
  "/downloads/cliplist-backend.zip": {
    key: "cliplist-backend.zip",
    upstreamUrl: "https://raw.githubusercontent.com/Shazin157/Cliplist/main/website/downloads/cliplist-backend.zip",
    contentType: "application/zip",
    filename: "cliplist-backend.zip",
    cacheControl: "public, max-age=3600",
  },
};

const UA_BROWSER =
  "Mozilla/5.0 (iPhone; CPU iPhone OS 18_5 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.5 Mobile/15E148 Safari/604.1";

const CATEGORIES = [
  "Places & Travel",
  "Food & Recipes",
  "Tools & Apps",
  "Books & Media",
  "Business & Content",
  "Fitness & Health",
  "Shopping",
  "How-To & Tips",
  "Other",
];

const STATIC_MIME = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "application/javascript; charset=utf-8",
  ".mjs": "application/javascript; charset=utf-8",
  ".svg": "image/svg+xml; charset=utf-8",
  ".png": "image/png",
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".webp": "image/webp",
  ".ico": "image/x-icon",
  ".webmanifest": "application/manifest+json; charset=utf-8",
  ".json": "application/json; charset=utf-8",
};

function withProperMime(pathname, response) {
  let cleanPath = pathname;
  if (cleanPath.endsWith("/")) cleanPath += "index.html";
  const dotIdx = cleanPath.lastIndexOf(".");
  if (dotIdx === -1) return response;
  const ext = cleanPath.slice(dotIdx).toLowerCase();
  const expected = STATIC_MIME[ext];
  if (!expected) return response;

  const current = (response.headers.get("content-type") || "").toLowerCase();
  const needsOverride =
    !current ||
    current.startsWith("text/plain") ||
    (expected.includes("charset=utf-8") && !current.includes("charset"));
  if (!needsOverride) return response;

  const headers = new Headers(response.headers);
  headers.set("Content-Type", expected);
  if (ext === ".html" || ext === ".css" || ext === ".js" || ext === ".svg") {
    headers.set("Cache-Control", "public, max-age=0, must-revalidate");
  }
  return new Response(response.body, {
    status: response.status,
    statusText: response.statusText,
    headers,
  });
}

export default {
  async fetch(request, env, ctx) {
    const url = new URL(request.url);

    if (url.pathname === "/health") {
      const [apkHead, zipHead] = await Promise.all([
        env.DOWNLOADS.head(R2_DOWNLOADS["/downloads/ClipList.apk"].key),
        env.DOWNLOADS.head(R2_DOWNLOADS["/downloads/cliplist-backend.zip"].key),
      ]);
      return Response.json({
        status: "ok",
        host: "cloudflare-workers",
        r2_apk_ready: Boolean(apkHead),
        r2_apk_bytes: apkHead ? apkHead.size : 0,
        r2_backend_zip_ready: Boolean(zipHead),
        r2_backend_zip_bytes: zipHead ? zipHead.size : 0,
      });
    }

    if (R2_DOWNLOADS[url.pathname]) {
      return handleR2Download(request, env, ctx, R2_DOWNLOADS[url.pathname]);
    }

    if (url.pathname === "/api/extract") {
      return handleExtractApi(request);
    }

    if (url.pathname === "/api/thumb") {
      return handleThumbProxy(request);
    }

    if (url.pathname === "/app") {
      return Response.redirect(`${url.origin}/app/`, 301);
    }

    const assetRes = await env.ASSETS.fetch(request);
    return withProperMime(url.pathname, assetRes);
  },
};

/* ---------------- Public URL & SSRF Guard ---------------- */

function validatePublicUrl(raw) {
  let parsed;
  try {
    parsed = new URL(raw);
  } catch {
    return null;
  }
  if (parsed.protocol !== "http:" && parsed.protocol !== "https:") return null;
  const host = parsed.hostname.toLowerCase();
  if (
    host === "localhost" ||
    host.endsWith(".localhost") ||
    host.endsWith(".local") ||
    host.endsWith(".internal") ||
    host === "::1" ||
    host.startsWith("fe80:") ||
    host.startsWith("fc") ||
    host.startsWith("fd")
  ) {
    return null;
  }
  const ipv4 = host.match(/^(\d+)\.(\d+)\.(\d+)\.(\d+)$/);
  if (ipv4) {
    const [a, b] = [Number(ipv4[1]), Number(ipv4[2])];
    if (
      a === 0 ||
      a === 10 ||
      a === 127 ||
      (a === 169 && b === 254) ||
      (a === 172 && b >= 16 && b <= 31) ||
      (a === 192 && b === 168) ||
      (a === 100 && b >= 64 && b <= 127)
    ) {
      return null;
    }
  }
  return parsed;
}

function detectPlatform(urlObj) {
  const host = urlObj.hostname.toLowerCase();
  if (host.includes("instagram.com") || host.includes("instagr.am")) return "instagram";
  if (host.includes("youtube.com") || host.includes("youtu.be")) return "youtube";
  if (host.includes("tiktok.com")) return "tiktok";
  if (host === "x.com" || host.endsWith(".x.com") || host.includes("twitter.com")) return "x";
  if (host.includes("reddit.com")) return "reddit";
  if (host.includes("github.com")) return "github";
  return "web";
}

function normalizeClipUrl(urlObj, platform) {
  const copy = new URL(urlObj.toString());
  for (const param of ["igsh", "igshid", "si", "utm_source", "utm_medium", "utm_campaign", "fbclid", "ref"]) {
    copy.searchParams.delete(param);
  }
  if (platform === "youtube") {
    const vid = extractYouTubeId(urlObj);
    if (vid) return `https://www.youtube.com/watch?v=${vid}`;
  }
  return copy.toString();
}

function extractYouTubeId(urlObj) {
  const host = urlObj.hostname.toLowerCase();
  if (host === "youtu.be") {
    return urlObj.pathname.replace(/^\//, "").split("/")[0] || "";
  }
  const v = urlObj.searchParams.get("v");
  if (v) return v;
  const m = urlObj.pathname.match(/\/(?:shorts|live|embed)\/([A-Za-z0-9_-]{6,})/);
  return m ? m[1] : "";
}

/* ---------------- HTML & Metadata Helpers ---------------- */

function decodeEntities(str) {
  if (!str) return "";
  return str
    .replace(/&amp;/g, "&")
    .replace(/&lt;/g, "<")
    .replace(/&gt;/g, ">")
    .replace(/&quot;/g, '"')
    .replace(/&#39;|&apos;/g, "'")
    .replace(/&#x([0-9a-fA-F]+);/g, (_, hex) => String.fromCodePoint(parseInt(hex, 16)))
    .replace(/&#(\d+);/g, (_, dec) => String.fromCodePoint(parseInt(dec, 10)));
}

function extractMetaTags(html) {
  const tags = {};
  const metaRegex = /<meta\s+[^>]*>/gi;
  let m;
  while ((m = metaRegex.exec(html)) !== null) {
    const tag = m[0];
    const keyM = tag.match(/(?:property|name)=["']([^"']+)["']/i);
    const valM = tag.match(/content=["']([^"']*)["']/i);
    if (keyM && valM && !tags[keyM[1].toLowerCase()]) {
      tags[keyM[1].toLowerCase()] = decodeEntities(valM[1]);
    }
  }
  const titleM = html.match(/<title[^>]*>([\s\S]*?)<\/title>/i);
  if (titleM) tags._title = decodeEntities(titleM[1].replace(/\s+/g, " ").trim());
  return tags;
}

function extractLinksFromText(text) {
  const out = [];
  const seen = new Set();
  const re = /https?:\/\/[^\s"'<>)\]]+/gi;
  let m;
  while ((m = re.exec(text)) !== null) {
    const u = m[0].replace(/[.,;!?]+$/, "");
    if (seen.has(u)) continue;
    if (/instagram\.com|youtube\.com|youtu\.be|w3\.org|schema\.org|ogp\.me/i.test(u)) continue;
    seen.add(u);
    let label = u;
    try {
      label = new URL(u).hostname.replace(/^www\./, "");
    } catch {}
    out.push({ label, url: u });
    if (out.length >= 10) break;
  }
  return out;
}

function extractChecklistItems(text, fallbackTitle) {
  const items = [];
  const seen = new Set();
  const lines = text.split(/\r?\n|(?=\d+\.\s)/).map((s) => s.trim()).filter(Boolean);

  for (const rawLine of lines) {
    const cleaned = rawLine
      .replace(/^[-*\u2022\u25AA\u2713\u2714\u2B50\u{1F539}\u{1F449}\s]+/u, "")
      .replace(/^\d{1,2}[.)]\s+/, "")
      .trim();
    if (cleaned.length < 5 || cleaned.length > 180) continue;
    if (/^https?:\/\//i.test(cleaned) && !cleaned.includes(" ")) continue;
    const key = cleaned.toLowerCase();
    if (seen.has(key)) continue;
    seen.add(key);
    items.push({ id: `it-${items.length + 1}`, title: cleaned, details: "", done: false });
    if (items.length >= 12) break;
  }

  if (items.length === 0 && fallbackTitle) {
    items.push({
      id: "it-1",
      title: `Review: ${fallbackTitle.slice(0, 120)}`,
      details: "",
      done: false,
    });
  }
  return items;
}

function classifyCategory(blob) {
  const t = blob.toLowerCase();
  if (/recipe|cook|ramen|pasta|bake|Coffee|cafe|restaurant|dish|kitchen|meal/i.test(t)) return "Food & Recipes";
  if (/tokyo|kyoto|travel|flight|hotel|itinerary|trip|beach|city|visit|airbnb/i.test(t)) return "Places & Travel";
  if (/github|api|ai|tool|software|app|vscode|docker|cli|python|code|self-hosted|cloud/i.test(t)) return "Tools & Apps";
  if (/workout|gym|protein|cardio|stretch|health|sleep|run|habit/i.test(t)) return "Fitness & Health";
  if (/book|movie|series|podcast|album|read|film|watch/i.test(t)) return "Books & Media";
  if (/marketing|startup|freelance|client|brand|content|youtube growth|hooks/i.test(t)) return "Business & Content";
  if (/amazon|buy|gear|desk|setup|keyboard|camera|price|deal/i.test(t)) return "Shopping";
  if (/how to|guide|tutorial|step|tips|trick|learn|hack/i.test(t)) return "How-To & Tips";
  return CATEGORIES[8];
}

function extractHashtags(text) {
  const tags = [];
  const seen = new Set();
  const re = /#([A-Za-z0-9_]{2,28})/g;
  let m;
  while ((m = re.exec(text)) !== null) {
    const tag = m[1].toLowerCase();
    if (!seen.has(tag)) {
      seen.add(tag);
      tags.push(tag);
    }
    if (tags.length >= 6) break;
  }
  return tags;
}

/* ---------------- Platform Extractors ---------------- */

async function extractYouTube(urlObj) {
  const videoId = extractYouTubeId(urlObj);
  const watchUrl = videoId ? `https://www.youtube.com/watch?v=${videoId}` : urlObj.toString();
  let title = "";
  let creator = "";
  let thumbnailUrl = videoId ? `https://i.ytimg.com/vi/${videoId}/hqdefault.jpg` : "";
  let rawCaption = "";
  let rawTranscript = "";

  try {
    const oeRes = await fetch(`https://www.youtube.com/oembed?url=${encodeURIComponent(watchUrl)}&format=json`);
    if (oeRes.ok) {
      const oe = await oeRes.json();
      title = oe.title || "";
      creator = oe.author_name || "";
      if (oe.thumbnail_url) thumbnailUrl = oe.thumbnail_url;
    }
  } catch {}

  try {
    const pageRes = await fetch(watchUrl, {
      headers: { "User-Agent": UA_BROWSER, "Accept-Language": "en-US,en;q=0.9" },
    });
    if (pageRes.ok) {
      const html = await pageRes.text();
      const playerM = html.match(/ytInitialPlayerResponse\s*=\s*(\{[\s\S]*?\});\s*(?:var|const|let|<\/script>)/);
      if (playerM) {
        try {
          const pr = JSON.parse(playerM[1]);
          const vd = pr?.videoDetails || {};
          if (!title && vd.title) title = vd.title;
          if (!creator && vd.author) creator = vd.author;
          rawCaption = vd.shortDescription || "";

          const tracks = pr?.captions?.playerCaptionsTracklistRenderer?.captionTracks || [];
          const enTrack = tracks.find((t) => (t.languageCode || "").startsWith("en")) || tracks[0];
          if (enTrack?.baseUrl) {
            const capRes = await fetch(enTrack.baseUrl);
            if (capRes.ok) {
              const xml = await capRes.text();
              rawTranscript = Array.from(xml.matchAll(/<text[^>]*>([\s\S]*?)<\/text>/g))
                .map((x) => decodeEntities(x[1].replace(/<[^>]+>/g, "")).trim())
                .filter(Boolean)
                .join(" ")
                .slice(0, 6000);
            }
          }
        } catch {}
      }
      if (!rawCaption) {
        const meta = extractMetaTags(html);
        rawCaption = meta["og:description"] || meta.description || "";
        if (!title) title = meta["og:title"] || meta._title || "";
      }
    }
  } catch {}

  return { title, creator, thumbnailUrl, rawCaption, rawTranscript, warning: "" };
}

async function extractInstagram(urlObj) {
  let title = "";
  let creator = "";
  let thumbnailUrl = "";
  let rawCaption = "";
  let warning = "";

  const codeMatch = urlObj.pathname.match(/\/(?:reel|reels|p|tv)\/([A-Za-z0-9_-]+)/);
  const shortcode = codeMatch ? codeMatch[1] : "";
  const candidates = [];
  if (shortcode) {
    candidates.push(`https://www.instagram.com/reel/${shortcode}/embed/captioned/`);
    candidates.push(`https://www.instagram.com/p/${shortcode}/embed/captioned/`);
  }
  candidates.push(urlObj.toString());

  for (const target of candidates) {
    try {
      const res = await fetch(target, {
        headers: { "User-Agent": UA_BROWSER, "Accept-Language": "en-US,en;q=0.9" },
        redirect: "follow",
      });
      if (!res.ok) continue;
      const html = await res.text();
      if (/login/i.test(res.url) && !html.includes("Caption") && !html.includes("og:description")) {
        continue;
      }
      const meta = extractMetaTags(html);
      const captionMatch = html.match(/class="Caption"[^>]*>([\s\S]*?)<\/div>/i);
      const userMatch = html.match(/class="UsernameText"[^>]*>([^<]+)</i);
      const imgMatch = html.match(/class="EmbeddedMediaImage"[^>]*src="([^"]+)"/i);

      if (userMatch && !creator) creator = decodeEntities(userMatch[1]).trim();
      if (captionMatch && !rawCaption) {
        rawCaption = decodeEntities(captionMatch[1].replace(/<[^>]+>/g, " ").replace(/\s+/g, " ")).trim();
      }
      if (imgMatch && !thumbnailUrl) thumbnailUrl = decodeEntities(imgMatch[1]);
      if (!rawCaption && (meta["og:description"] || meta.description)) {
        rawCaption = meta["og:description"] || meta.description;
      }
      if (!thumbnailUrl && meta["og:image"]) thumbnailUrl = meta["og:image"];
      if (!title && (meta["og:title"] || meta._title)) {
        title = (meta["og:title"] || meta._title).replace(/\s*\|\s*Instagram.*$/i, "").trim();
      }
      if (rawCaption || thumbnailUrl) break;
    } catch {}
  }

  if (!rawCaption && !title) {
    warning = "Instagram rate-limited edge preview for this Reel — link saved! Add notes or paste caption for richer points.";
    title = shortcode ? `Instagram Reel (${shortcode})` : "Instagram Reel";
  }

  return { title, creator, thumbnailUrl, rawCaption, rawTranscript: "", warning };
}

async function extractGenericWeb(urlObj, platform) {
  let title = "";
  let creator = "";
  let thumbnailUrl = "";
  let rawCaption = "";
  let warning = "";

  if (platform === "tiktok") {
    try {
      const oeRes = await fetch(`https://www.tiktok.com/oembed?url=${encodeURIComponent(urlObj.toString())}`);
      if (oeRes.ok) {
        const oe = await oeRes.json();
        title = oe.title || "";
        creator = oe.author_name || "";
        thumbnailUrl = oe.thumbnail_url || "";
      }
    } catch {}
  }

  try {
    const res = await fetch(urlObj.toString(), {
      headers: { "User-Agent": UA_BROWSER, "Accept-Language": "en-US,en;q=0.9" },
      redirect: "follow",
    });
    if (res.ok && (res.headers.get("content-type") || "").includes("html")) {
      const html = (await res.text()).slice(0, 250000);
      const meta = extractMetaTags(html);
      if (!title) title = meta["og:title"] || meta["twitter:title"] || meta._title || urlObj.hostname;
      if (!rawCaption) rawCaption = meta["og:description"] || meta.description || meta["twitter:description"] || "";
      if (!thumbnailUrl) thumbnailUrl = meta["og:image"] || meta["twitter:image"] || "";
      if (!creator) creator = meta.author || urlObj.hostname.replace(/^www\./, "");
    }
  } catch {
    warning = "Could not fetch full page metadata — link saved directly.";
  }

  return { title, creator, thumbnailUrl, rawCaption, rawTranscript: "", warning };
}

async function handleExtractApi(request) {
  if (request.method !== "POST") {
    return Response.json({ error: "Method not allowed" }, { status: 405 });
  }

  let body;
  try {
    body = await request.json();
  } catch {
    return Response.json({ error: "Invalid JSON payload" }, { status: 400 });
  }

  const rawUrl = String(body.url || "").trim();
  const userNotes = String(body.notes || "").trim();
  const urlMatch = rawUrl.match(/https?:\/\/[^\s]+/i);
  const candidateUrl = urlMatch ? urlMatch[0] : rawUrl;
  const parsed = validatePublicUrl(candidateUrl);
  if (!parsed) {
    return Response.json({ error: "Please enter a valid public http/https URL." }, { status: 400 });
  }

  const platform = detectPlatform(parsed);
  const normalizedUrl = normalizeClipUrl(parsed, platform);

  let data;
  if (platform === "youtube") {
    data = await extractYouTube(parsed);
  } else if (platform === "instagram") {
    data = await extractInstagram(parsed);
  } else {
    data = await extractGenericWeb(parsed, platform);
  }

  const combinedText = [data.title, data.rawCaption, data.rawTranscript, userNotes].filter(Boolean).join("\n");
  const cleanTitle = (data.title || data.rawCaption || parsed.hostname).replace(/\s+/g, " ").trim().slice(0, 110);
  const summarySource = data.rawCaption || data.rawTranscript || userNotes || cleanTitle;
  const summary = summarySource.replace(/\s+/g, " ").trim().slice(0, 260);
  const items = extractChecklistItems(
    [userNotes, data.rawCaption, data.rawTranscript].filter(Boolean).join("\n"),
    cleanTitle,
  );
  const links = extractLinksFromText(combinedText);
  const category = classifyCategory(combinedText);
  const tags = extractHashtags(combinedText);
  const now = new Date().toISOString();

  const clip = {
    id: `cf-${Date.now()}-${Math.random().toString(36).slice(2, 7)}`,
    url: parsed.toString(),
    normalizedUrl,
    platform,
    title: cleanTitle,
    creator: data.creator || parsed.hostname.replace(/^www\./, ""),
    thumbnailUrl: data.thumbnailUrl || "",
    summary,
    category,
    tags,
    aiProvider: "Cloudflare Web Extract",
    links,
    items,
    rawCaption: data.rawCaption || "",
    rawTranscript: data.rawTranscript || "",
    userNotes,
    createdAt: now,
    updatedAt: now,
  };

  console.log(
    JSON.stringify({
      event: "web_extract",
      platform,
      has_thumb: Boolean(clip.thumbnailUrl),
      item_count: clip.items.length,
    }),
  );

  return Response.json({ clip, warning: data.warning || "" });
}

/* ---------------- Thumbnail Proxy (CORS/CORP Safe for iOS Safari) ---------------- */

async function handleThumbProxy(request) {
  if (request.method !== "GET") {
    return new Response("Method Not Allowed", { status: 405 });
  }
  const reqUrl = new URL(request.url);
  const targetParam = reqUrl.searchParams.get("url") || "";
  const target = validatePublicUrl(targetParam);
  if (!target) {
    return new Response("Invalid thumbnail URL", { status: 400 });
  }

  try {
    const upstream = await fetch(target.toString(), {
      headers: {
        "User-Agent": UA_BROWSER,
        Accept: "image/avif,image/webp,image/png,image/jpeg,*/*;q=0.8",
      },
      redirect: "follow",
    });
    if (!upstream.ok || !upstream.body) {
      return new Response("Thumbnail unavailable", { status: 502 });
    }
    const ct = upstream.headers.get("content-type") || "image/jpeg";
    if (!ct.toLowerCase().startsWith("image/")) {
      return new Response("Unsupported media type", { status: 415 });
    }
    const headers = new Headers();
    headers.set("Content-Type", ct);
    headers.set("Cache-Control", "public, max-age=86400");
    headers.set("Cross-Origin-Resource-Policy", "same-origin");
    return new Response(upstream.body, { status: 200, headers });
  } catch {
    return new Response("Thumbnail fetch failed", { status: 502 });
  }
}

/* ---------------- R2 Download Handler ---------------- */

async function ensureAssetInR2(env, ctx, cfg) {
  const existing = await env.DOWNLOADS.head(cfg.key);
  if (existing) return existing;

  const upstream = await fetch(cfg.upstreamUrl, { redirect: "follow" });
  if (!upstream.ok || !upstream.body) {
    console.error(
      JSON.stringify({
        event: "r2_seed_failed",
        key: cfg.key,
        status: upstream.status,
        url: cfg.upstreamUrl,
      }),
    );
    return null;
  }

  const contentLength = Number(upstream.headers.get("content-length") || "0");
  let uploadBody = upstream.body;
  let pipePromise = null;
  if (contentLength > 0 && typeof FixedLengthStream === "function") {
    const { readable, writable } = new FixedLengthStream(contentLength);
    pipePromise = upstream.body.pipeTo(writable);
    ctx.waitUntil(pipePromise);
    uploadBody = readable;
  }

  const stored = await env.DOWNLOADS.put(cfg.key, uploadBody, {
    httpMetadata: {
      contentType: cfg.contentType,
      contentDisposition: `attachment; filename="${cfg.filename}"`,
      cacheControl: cfg.cacheControl,
    },
  });
  if (pipePromise) await pipePromise;

  console.log(
    JSON.stringify({
      event: "r2_seeded",
      key: cfg.key,
      size: stored ? stored.size : contentLength,
    }),
  );
  return stored;
}

async function handleR2Download(request, env, ctx, cfg) {
  if (request.method !== "GET" && request.method !== "HEAD") {
    return new Response("Method Not Allowed", {
      status: 405,
      headers: { Allow: "GET, HEAD" },
    });
  }

  const seeded = await ensureAssetInR2(env, ctx, cfg);
  if (!seeded) {
    return Response.json(
      { error: `Could not load ${cfg.filename} from storage.` },
      { status: 502 },
    );
  }

  const rangeHeader = request.headers.get("range");
  if (request.method === "HEAD") {
    const headers = buildR2Headers(seeded);
    headers.set("Content-Length", String(seeded.size));
    return new Response(null, { status: 200, headers });
  }

  const obj = await env.DOWNLOADS.get(
    cfg.key,
    rangeHeader ? { range: request.headers } : undefined,
  );
  if (!obj) {
    return Response.json({ error: `${cfg.filename} not found` }, { status: 404 });
  }

  const headers = buildR2Headers(obj);
  let status = 200;

  if (rangeHeader && obj.range) {
    const offset = obj.range.offset ?? 0;
    const length = obj.range.length ?? obj.size;
    const end = offset + length - 1;
    headers.set("Content-Range", `bytes ${offset}-${end}/${obj.size}`);
    headers.set("Content-Length", String(length));
    status = 206;
  } else {
    headers.set("Content-Length", String(obj.size));
  }

  console.log(
    JSON.stringify({
      event: "r2_download",
      key: cfg.key,
      status,
      range: rangeHeader || null,
      size: obj.size,
    }),
  );

  return new Response(obj.body, { status, headers });
}

function buildR2Headers(obj) {
  const headers = new Headers();
  obj.writeHttpMetadata(headers);
  headers.set("Accept-Ranges", "bytes");
  headers.set("X-Content-Type-Options", "nosniff");
  if (obj.httpEtag) headers.set("ETag", obj.httpEtag);
  return headers;
}
