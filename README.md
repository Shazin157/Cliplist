# ClipList — Save & Scan Ideas from Instagram and YouTube

Share any **YouTube** video/Short or **Instagram** Reel/post/carousel from your Android phone's Share menu. ClipList scans the caption, spoken audio, and on-screen text to save clean **summaries**, **bullet/numbered points**, and **clickable links**—cached directly on your phone for **100% offline reading**.

Switch anytime in one tap inside the app between:
- **Laptop (`Local AI`)** — runs free on your Windows PC (`Ollama qwen3.5:4b` + `Faster-Whisper` + `RapidOCR`).
- **Gemini (`Cloud`)** — works over **mobile data** anywhere, even when your laptop is off (uses your own free `GEMINI_API_KEY`).
- **Auto** — tries Laptop first, falls back to Cloud Gemini automatically.

---

## 1. Run the Local Laptop Backend (Windows PC)

1. Copy `backend\.env.example` to `backend\.env` (optionally set `API_TOKEN` for Wi-Fi auth and `GEMINI_API_KEY`).
2. Start the server:
   ```powershell
   powershell -ExecutionPolicy Bypass -File .\backend\start_backend.ps1
   ```
   The API runs on `http://0.0.0.0:8000` (docs at `http://localhost:8000/docs`).

---

## 2. Deploy the Cloud Backend (Works on Mobile Data When Laptop Is Off)

The `backend\` folder includes [Dockerfile](backend/Dockerfile), [requirements-cloud.txt](backend/requirements-cloud.txt), and [render.yaml](backend/render.yaml) for zero-cost Docker hosting (e.g., **Render**, **Fly.io**, or **Koyeb**):

1. Push `backend\` (or this repo) to GitHub and create a **Docker Web Service** (Root Directory: `backend`, or Blueprint using `backend/render.yaml`).
2. Set environment variables on your cloud host:
   - `CLOUD_MODE=true`
   - `AI_MODE=gemini`
   - `GEMINI_API_KEY=<your_free_google_ai_studio_key>`
   - `API_TOKEN=<strong_random_secret>` *(locks the public API so only your phone can use it)*
3. Copy your cloud `https://...` URL and `API_TOKEN` into **ClipList → Settings → Cloud Server** on your phone, then tap **Save & Test Cloud**.

---

## 3. Security Highlights
- **Secret `API_TOKEN` (`X-API-Key`):** Constant-time verification (`hmac.compare_digest`) blocks unauthorized requests on all endpoints.
- **HTTPS Enforced for Cloud:** Android rejects `http://` URLs for non-local/cloud hosts and encrypts `API_TOKEN` using **Android Keystore** (`AES/GCM/NoPadding`).
- **Server-Side Keys:** `GEMINI_API_KEY` stays strictly on your server—never compiled into the APK.
- **SSRF & Upload Guards:** Blocks private/metadata IPs (`127.0.0.1`, `169.254.169.254`, etc.) and validates image uploads (`10 MB` max).
