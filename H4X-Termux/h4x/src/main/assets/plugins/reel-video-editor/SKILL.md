# Reel Video Editor Skill (FFmpeg / Termux)

Use this plugin whenever the user asks to **edit a video, make a Reel/Short (9:16), trim/cut, change speed (slowmo/fast), add music, apply color filter, burn subtitles, add watermark text, extract audio, or compress a video**.

## How to Execute
Call `run_plugin_script(plugin_id="reel-video-editor", args="<action> ...")` after confirming the input file path (usually `/sdcard/DCIM/Camera/...` or `/sdcard/Download/...`).

## Supported Actions
- `reels <in> <out>` — Converts landscape/square video into crisp 1080x1920 (9:16) Reel with blurred ambient background.
- `trim <in> <start_sec> <duration_sec> <out>` — Fast cut from start time for duration seconds.
- `speed <in> <factor> <out>` — Smooth video + audio speed change (`0.5` slowmo, `1.5` fast, `2.0` hyper).
- `filter <in> <cinematic|warm|cool|bw|cyberpunk> <out>` — Applies color grading preset.
- `music <in> <audio> <out> [vol]` — Mixes background music (default volume `0.25`) keeping original audio clear.
- `text <in> "Title" <out>` — Adds bold centered bottom watermark/title overlay.
- `subtitles <in> <file.srt> <out>` — Burns `.srt` captions cleanly into the video.
- `thumbnail <in> <sec> <out.jpg>` — Extracts crisp preview thumbnail frame.
- `audio <in> <out.mp3>` — Extracts audio track as MP3.
- `compress <in> <out>` — Shrinks large video nicely for WhatsApp/Instagram sharing.

## Tips
- If FFmpeg is missing, the script auto-installs it with `pkg install -y ffmpeg` (or run `termux-media-setup` first).
- Always save edited outputs inside `/sdcard/Movies/H4X_Edits/` unless the user requests another path so it shows up directly in Phone Gallery!
- Report the exact output path and file size after completion.
