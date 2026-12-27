#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

MODE="${1:-check}"
if [ "$MODE" = "install" ]; then
  pkg update -y
  pkg install -y ffmpeg python curl git
  pip install -U yt-dlp || true
fi

echo "=== H4X Media Tools Check ==="
command -v ffmpeg >/dev/null 2>&1 && echo "ffmpeg: OK ($(ffmpeg -version | head -n 1))" || echo "ffmpeg: MISSING"
command -v python3 >/dev/null 2>&1 && echo "python3: OK ($(python3 --version))" || echo "python3: MISSING"
command -v yt-dlp >/dev/null 2>&1 && echo "yt-dlp: OK ($(yt-dlp --version))" || echo "yt-dlp: MISSING"
mkdir -p /sdcard/Movies/H4X_Edits 2>/dev/null || true
echo "Output folder: /sdcard/Movies/H4X_Edits"
