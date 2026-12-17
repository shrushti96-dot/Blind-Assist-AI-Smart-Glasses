import logging
import os
import time
from collections import defaultdict, deque
from typing import Deque, Dict, Optional

import httpx
from fastapi import Depends, FastAPI, File, Form, Header, HTTPException, Request, UploadFile, status
from fastapi.responses import JSONResponse

# Zero sensitive transcript or audio content logging.
logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(message)s")
logger = logging.getLogger("neuroedge_sarvam_proxy")

SARVAM_API_KEY = os.environ.get("SARVAM_API_KEY", "").strip()
PROXY_AUTH_TOKEN = os.environ.get("NEUROEDGE_PROXY_TOKEN", "").strip()
SARVAM_STT_URL = "https://api.sarvam.ai/speech-to-text"
MAX_AUDIO_BYTES = int(os.environ.get("MAX_AUDIO_BYTES", str(2 * 1024 * 1024)))  # 2 MiB max (~64s 16kHz PCM)
RATE_LIMIT_MAX_REQ = int(os.environ.get("RATE_LIMIT_MAX_REQ", "30"))
RATE_LIMIT_WINDOW_SEC = int(os.environ.get("RATE_LIMIT_WINDOW_SEC", "60"))
REQUEST_TIMEOUT_SEC = float(os.environ.get("SARVAM_TIMEOUT_SEC", "15.0"))

_rate_buckets: Dict[str, Deque[float]] = defaultdict(deque)

app = FastAPI(title="NeuroEdge V2 Sarvam STT Proxy", version="1.0.0")


def verify_client_token(authorization: Optional[str] = Header(default=None)) -> None:
    if not PROXY_AUTH_TOKEN:
        raise HTTPException(
            status_code=status.HTTP_503_SERVICE_UNAVAILABLE,
            detail="Server auth token not configured."
        )
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=status.HTTP_401_UNAUTHORIZED, detail="Missing bearer token.")
    provided = authorization.removeprefix("Bearer ").strip()
    if provided != PROXY_AUTH_TOKEN:
        raise HTTPException(status_code=status.HTTP_403_FORBIDDEN, detail="Invalid bearer token.")


def enforce_rate_limit(request: Request) -> None:
    client_ip = request.client.host if request.client else "unknown"
    now = time.monotonic()
    bucket = _rate_buckets[client_ip]
    while bucket and (now - bucket[0]) > RATE_LIMIT_WINDOW_SEC:
        bucket.popleft()
    if len(bucket) >= RATE_LIMIT_MAX_REQ:
        raise HTTPException(status_code=status.HTTP_429_TOO_MANY_REQUESTS, detail="Rate limit exceeded.")
    bucket.append(now)


@app.get("/health")
async def health() -> dict:
    return {
        "status": "ok",
        "sarvam_configured": bool(SARVAM_API_KEY),
        "auth_configured": bool(PROXY_AUTH_TOKEN),
    }


@app.post("/speech-to-text", dependencies=[Depends(verify_client_token), Depends(enforce_rate_limit)])
async def proxy_speech_to_text(
    file: UploadFile = File(...),
    model: str = Form(default="saaras:v4"),
    language_code: str = Form(default="unknown"),
    mode: str = Form(default="transcribe"),
):
    if not SARVAM_API_KEY:
        raise HTTPException(status_code=status.HTTP_503_SERVICE_UNAVAILABLE, detail="Sarvam key missing.")

    # Read strictly in memory, capped at MAX_AUDIO_BYTES; never persisted to disk.
    chunks = []
    total = 0
    while True:
        chunk = await file.read(65536)
        if not chunk:
            break
        total += len(chunk)
        if total > MAX_AUDIO_BYTES:
            raise HTTPException(
                status_code=status.HTTP_413_REQUEST_ENTITY_TOO_LARGE,
                detail="Audio payload exceeds maximum upload size."
            )
        chunks.append(chunk)
    audio_bytes = b"".join(chunks)
    if not audio_bytes:
        raise HTTPException(status_code=status.HTTP_400_BAD_REQUEST, detail="Empty audio upload.")

    headers = {"api-subscription-key": SARVAM_API_KEY}
    files = {"file": ("utterance.wav", audio_bytes, file.content_type or "audio/wav")}
    data = {"model": model, "language_code": language_code, "mode": mode}

    try:
        async with httpx.AsyncClient(timeout=REQUEST_TIMEOUT_SEC) as client:
            resp = await client.post(SARVAM_STT_URL, headers=headers, files=files, data=data)
    except httpx.TimeoutException:
        logger.warning("Upstream Sarvam STT timeout bytes=%d", len(audio_bytes))
        raise HTTPException(status_code=status.HTTP_504_GATEWAY_TIMEOUT, detail="Speech provider timeout.")
    except httpx.HTTPError:
        logger.warning("Upstream Sarvam STT connection error")
        raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail="Speech provider unreachable.")

    if resp.status_code >= 400:
        logger.warning("Upstream Sarvam STT error status=%d", resp.status_code)
        raise HTTPException(status_code=status.HTTP_502_BAD_GATEWAY, detail="Upstream speech rejection.")

    payload = resp.json()
    logger.info("Sarvam proxy ok lang=%s", payload.get("language_code"))
    return JSONResponse(
        content={
            "transcript": payload.get("transcript", ""),
            "language_code": payload.get("language_code"),
            "language_probability": payload.get("language_probability"),
        }
    )
