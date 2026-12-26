#!/data/data/com.termux/files/usr/bin/bash
set -euo pipefail

# H4X Reel Video Editor Plugin (Termux FFmpeg)
if ! command -v ffmpeg >/dev/null 2>&1; then
  echo "[reel-video-editor] ffmpeg not found, installing..."
  pkg install -y ffmpeg
fi

ACTION="${1:-help}"
mkdir -p /sdcard/Movies/H4X_Edits 2>/dev/null || true

case "$ACTION" in
  reels)
    IN="${2:?Usage: reels <input> <output>}"
    OUT="${3:-/sdcard/Movies/H4X_Edits/reel_$(date +%s).mp4}"
    ffmpeg -y -i "$IN" -lavfi \
      "[0:v]scale=1080:1920:force_original_aspect_ratio=increase,crop=1080:1920,boxblur=20:10[bg];[0:v]scale=1080:1920:force_original_aspect_ratio=decrease[fg];[bg][fg]overlay=(W-w)/2:(H-h)/2" \
      -c:v libx264 -preset fast -crf 23 -c:a aac -b:a 128k "$OUT"
    echo "DONE: $OUT"
    ;;
  trim)
    IN="${2:?Usage: trim <input> <start_sec> <duration_sec> <output>}"
    START="${3:-0}"
    DUR="${4:-15}"
    OUT="${5:-/sdcard/Movies/H4X_Edits/trim_$(date +%s).mp4}"
    ffmpeg -y -ss "$START" -i "$IN" -t "$DUR" -c:v libx264 -preset fast -crf 22 -c:a aac "$OUT"
    echo "DONE: $OUT"
    ;;
  speed)
    IN="${2:?Usage: speed <input> <factor> <output>}"
    FACTOR="${3:-1.5}"
    OUT="${4:-/sdcard/Movies/H4X_Edits/speed_$(date +%s).mp4}"
    VPTS=$(awk "BEGIN { printf \"%.4f\", 1/$FACTOR }")
    ffmpeg -y -i "$IN" -filter_complex "[0:v]setpts=${VPTS}*PTS[v];[0:a]atempo=${FACTOR}[a]" \
      -map "[v]" -map "[a]" -c:v libx264 -preset fast -crf 23 -c:a aac "$OUT"
    echo "DONE: $OUT"
    ;;
  filter)
    IN="${2:?Usage: filter <input> <cinematic|warm|cool|bw|cyberpunk> <output>}"
    STYLE="${3:-cinematic}"
    OUT="${4:-/sdcard/Movies/H4X_Edits/filter_${STYLE}_$(date +%s).mp4}"
    case "$STYLE" in
      cinematic) VF="eq=contrast=1.12:saturation=0.92:brightness=-0.02,curves=preset=cross_process" ;;
      warm)      VF="eq=saturation=1.15:contrast=1.06,colorbalance=rs=.08:gs=.02:bs=-.08" ;;
      cool)      VF="eq=saturation=1.08:contrast=1.08,colorbalance=rs=-.06:gs=.02:bs=.10" ;;
      bw)        VF="hue=s=0,eq=contrast=1.2" ;;
      cyberpunk) VF="eq=contrast=1.22:saturation=1.45,colorbalance=rs=.06:gs=-.08:bs=.14" ;;
      *)         VF="eq=contrast=1.1:saturation=1.1" ;;
    esac
    ffmpeg -y -i "$IN" -vf "$VF" -c:v libx264 -preset fast -crf 22 -c:a copy "$OUT"
    echo "DONE: $OUT"
    ;;
  music)
    IN="${2:?Usage: music <input> <audio> <output> [vol]}"
    AUD="${3:?Audio file required}"
    OUT="${4:-/sdcard/Movies/H4X_Edits/music_$(date +%s).mp4}"
    VOL="${5:-0.25}"
    ffmpeg -y -i "$IN" -stream_loop -1 -i "$AUD" \
      -filter_complex "[1:a]volume=${VOL}[bg];[0:a][bg]amix=inputs=2:duration=first:dropout_transition=2[a]" \
      -map 0:v -map "[a]" -c:v copy -c:a aac -shortest "$OUT"
    echo "DONE: $OUT"
    ;;
  text)
    IN="${2:?Usage: text <input> <text> <output>}"
    TXT="${3:-H4X Edit}"
    OUT="${4:-/sdcard/Movies/H4X_Edits/text_$(date +%s).mp4}"
    SAFE_TXT=$(printf '%s' "$TXT" | sed "s/:/\\:/g; s/'/\\'/g")
    ffmpeg -y -i "$IN" -vf "drawtext=text='${SAFE_TXT}':fontcolor=white:fontsize=46:box=1:boxcolor=black@0.48:boxborderw=14:x=(w-text_w)/2:y=h-th-90" \
      -c:v libx264 -preset fast -crf 22 -c:a copy "$OUT"
    echo "DONE: $OUT"
    ;;
  subtitles)
    IN="${2:?Usage: subtitles <input> <subs.srt> <output>}"
    SRT="${3:?SRT file required}"
    OUT="${4:-/sdcard/Movies/H4X_Edits/subs_$(date +%s).mp4}"
    ffmpeg -y -i "$IN" -vf "subtitles='${SRT}':force_style='FontSize=20,PrimaryColour=&H00FFFFFF,OutlineColour=&H00000000,BorderStyle=1,Outline=2,Alignment=2,MarginV=35'" \
      -c:v libx264 -preset fast -crf 22 -c:a copy "$OUT"
    echo "DONE: $OUT"
    ;;
  thumbnail)
    IN="${2:?Usage: thumbnail <input> <sec> <output.jpg>}"
    SEC="${3:-2}"
    OUT="${4:-/sdcard/Movies/H4X_Edits/thumb_$(date +%s).jpg}"
    ffmpeg -y -ss "$SEC" -i "$IN" -frames:v 1 -q:v 2 "$OUT"
    echo "DONE: $OUT"
    ;;
  audio)
    IN="${2:?Usage: audio <input> <output.mp3>}"
    OUT="${3:-/sdcard/Movies/H4X_Edits/audio_$(date +%s).mp3}"
    ffmpeg -y -i "$IN" -vn -c:a libmp3lame -q:a 2 "$OUT"
    echo "DONE: $OUT"
    ;;
  compress)
    IN="${2:?Usage: compress <input> <output>}"
    OUT="${3:-/sdcard/Movies/H4X_Edits/compressed_$(date +%s).mp4}"
    ffmpeg -y -i "$IN" -c:v libx264 -preset medium -crf 28 -c:a aac -b:a 96k "$OUT"
    echo "DONE: $OUT"
    ;;
  *)
    echo "Actions: reels | trim | speed | filter | music | text | subtitles | thumbnail | audio | compress"
    exit 1
    ;;
esac

if [ -n "${OUT:-}" ] && [ -f "$OUT" ]; then
  ls -lh "$OUT"
fi
