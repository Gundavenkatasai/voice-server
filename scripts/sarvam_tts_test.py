#!/usr/bin/env python3
"""Minimal Sarvam AI Text-to-Speech (bulbul:v3) first-call test script.

Reads SARVAM_API_KEY strictly from the environment (or local .env file).
Never hardcodes, prints, or commits the API key.

Docs: https://docs.sarvam.ai/api/getting-started/welcome
Usage:
    SARVAM_API_KEY=... python3 scripts/sarvam_tts_test.py
"""

import base64
import json
import os
import sys
import urllib.error
import urllib.request
from pathlib import Path

ENDPOINT = "https://api.sarvam.ai/text-to-speech"
OUTPUT_FILE = Path(__file__).parent / "sarvam_test_output.wav"


def load_dotenv_key(key_name: str) -> str:
    value = os.environ.get(key_name, "").strip()
    if value:
        return value
    env_path = Path(__file__).resolve().parent.parent / ".env"
    if env_path.exists():
        for line in env_path.read_text(encoding="utf-8").splitlines():
            stripped = line.strip()
            if not stripped or stripped.startswith("#") or "=" not in stripped:
                continue
            k, v = stripped.split("=", 1)
            if k.strip() == key_name:
                return v.strip().strip('"').strip("'")
    return ""


def main() -> int:
    api_key = load_dotenv_key("SARVAM_API_KEY")
    if not api_key or "YOUR_" in api_key:
        print(
            "ERROR: SARVAM_API_KEY is not set. Add it in your AI Studio Secrets panel "
            "or local gitignored .env file, then re-run.",
            file=sys.stderr,
        )
        return 1

    payload = {
        "text": "నమస్కారం! నేను కవిత, మీ ఎకో అసిస్ట్ AI కాల్ అసిస్టెంట్‌ని. ఎలా సహాయం చేయగలను?",
        "language_code": "te-IN",
        "model": "bulbul:v3",
        "speaker": "priya",
    }

    req = urllib.request.Request(
        ENDPOINT,
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "api-subscription-key": api_key,
            "Content-Type": "application/json",
        },
        method="POST",
    )

    try:
        with urllib.request.urlopen(req, timeout=25) as resp:
            status = resp.status
            body = json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as err:
        err_body = err.read().decode("utf-8", errors="replace")
        print(f"HTTP ERROR {err.code}: {err_body}", file=sys.stderr)
        return 1
    except urllib.error.URLError as err:
        print(f"NETWORK ERROR: {err.reason}", file=sys.stderr)
        return 1

    audios = body.get("audios") or []
    if not audios:
        print("ERROR: No audio returned in response.", file=sys.stderr)
        return 1

    wav_bytes = base64.b64decode(audios[0])
    OUTPUT_FILE.write_bytes(wav_bytes)
    print(f"OK status={status}")
    print(f"request_id={body.get('request_id', 'n/a')}")
    print(f"saved={OUTPUT_FILE} ({len(wav_bytes)} bytes)")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
