# NeuroEdge V2 Secure Sarvam STT Backend Proxy

Minimal HTTPS-ready FastAPI proxy keeping `SARVAM_API_KEY` strictly on the server so no API credentials are embedded in Android APKs or Git.

## Features
- Server-side `SARVAM_API_KEY` environment variable (never returned to clients).
- Mandatory `Authorization: Bearer <NEUROEDGE_PROXY_TOKEN>` client check.
- Per-IP sliding-window rate limit (`30` requests / `60 s` default).
- Strict memory-bounded audio upload (`<= 2 MiB`), `15 s` upstream timeout.
- Zero disk audio retention and zero transcript content logging.
- Targets Sarvam `saaras:v4`, `language_code=unknown`, `mode=transcribe` returning `transcript`, `language_code`, and `language_probability`.

## One-Time Owner Setup (HTTPS Cloud Host)

Deploy the `Dockerfile` on any HTTPS-terminating host (e.g. Cloud Run, Render, Fly.io, Railway) with environment variables from `.env.example`:

1. Set `SARVAM_API_KEY` and generate a strong `NEUROEDGE_PROXY_TOKEN`.
2. Deploy via `docker build` or platform Dockerfile deploy behind TLS (`https://your-proxy.example.com/`).
3. In Android `Final Product/BlindAssistCompanion/local.properties` (git-ignored):
   ```properties
   SARVAM_PROXY_URL=https://your-proxy.example.com/
   SARVAM_PROXY_TOKEN=your_generated_bearer_token
   ```
4. Rebuild the debug APK. NeuroEdge routes online speech requests through your HTTPS proxy without embedding `SARVAM_API_KEY` in the APK.

*(Note: Android also supports local development fallback if only `SARVAM_API_KEY` is provided in git-ignored `local.properties`.)*
