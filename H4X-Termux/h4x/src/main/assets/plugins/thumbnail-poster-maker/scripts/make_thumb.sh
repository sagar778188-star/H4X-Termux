#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

if ! command -v ffmpeg >/dev/null 2>&1; then
  pkg install -y ffmpeg
fi

MODE="${1:-youtube}"
IN="${2:?Input video or image required}"
TITLE="${3:-H4X}"
OUT="${4:-/sdcard/Movies/H4X_Edits/thumb_${MODE}_$(date +%s).jpg}"
mkdir -p /sdcard/Movies/H4X_Edits 2>/dev/null || true

SAFE_TITLE=$(printf '%s' "$TITLE" | sed "s/:/\\:/g; s/'/\\'/g")

case "$MODE" in
  reel)
    ffmpeg -y -i "$IN" -frames:v 1 \
      -vf "scale=1080:1920:force_original_aspect_ratio=increase,crop=1080:1920,eq=contrast=1.18:saturation=1.32,drawtext=text='${SAFE_TITLE}':fontcolor=yellow:fontsize=76:box=1:boxcolor=black@0.65:boxborderw=20:x=(w-text_w)/2:y=h*0.72" \
      -q:v 2 "$OUT"
    ;;
  *)
    ffmpeg -y -i "$IN" -frames:v 1 \
      -vf "scale=1280:720:force_original_aspect_ratio=increase,crop=1280:720,eq=contrast=1.18:saturation=1.32,drawtext=text='${SAFE_TITLE}':fontcolor=white:fontsize=64:box=1:boxcolor=black@0.65:boxborderw=18:x=(w-text_w)/2:y=h-th-60" \
      -q:v 2 "$OUT"
    ;;
esac
echo "DONE: $OUT"
ls -lh "$OUT"
