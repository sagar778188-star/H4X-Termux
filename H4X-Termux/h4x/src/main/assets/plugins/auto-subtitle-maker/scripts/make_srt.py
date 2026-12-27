#!/data/data/com.termux/files/usr/bin/python3
import os
import subprocess
import sys

def fmt_time(sec: float) -> str:
    ms = int(round((sec - int(sec)) * 1000))
    total = int(sec)
    h, rem = divmod(total, 3600)
    m, s = divmod(rem, 60)
    return f"{h:02d}:{m:02d}:{s:02d},{ms:03d}"

def text_to_srt(raw: str, duration: float, out_path: str):
    if os.path.isfile(raw):
        with open(raw, "r", encoding="utf-8", errors="ignore") as f:
            text = f.read().strip()
    else:
        text = raw.strip()
    words = text.split()
    if not words:
        raise SystemExit("No text provided for subtitles.")
    chunks = [" ".join(words[i:i+4]) for i in range(0, len(words), 4)]
    step = max(0.8, duration / len(chunks))
    os.makedirs(os.path.dirname(out_path) or ".", exist_ok=True)
    with open(out_path, "w", encoding="utf-8") as f:
        for idx, chunk in enumerate(chunks):
            start = idx * step
            end = min(duration, (idx + 1) * step) if idx < len(chunks) - 1 else max(start + 0.8, duration)
            f.write(f"{idx+1}\n{fmt_time(start)} --> {fmt_time(end)}\n{chunk}\n\n")
    print(f"DONE: {out_path} ({len(chunks)} captions)")

def burn_srt(video_in: str, srt_in: str, video_out: str):
    os.makedirs(os.path.dirname(video_out) or ".", exist_ok=True)
    cmd = [
        "ffmpeg", "-y", "-i", video_in,
        "-vf", f"subtitles='{srt_in}':force_style='FontSize=21,PrimaryColour=&H0000FFFF,OutlineColour=&H00000000,BorderStyle=1,Outline=2.5,Alignment=2,MarginV=40'",
        "-c:v", "libx264", "-preset", "fast", "-crf", "22", "-c:a", "copy", video_out
    ]
    subprocess.check_call(cmd)
    print(f"DONE: {video_out}")

if __name__ == "__main__":
    mode = sys.argv[1] if len(sys.argv) > 1 else "help"
    if mode == "text_to_srt" and len(sys.argv) >= 5:
        text_to_srt(sys.argv[2], float(sys.argv[3]), sys.argv[4])
    elif mode == "burn" and len(sys.argv) >= 5:
        burn_srt(sys.argv[2], sys.argv[3], sys.argv[4])
    else:
        print("Usage: text_to_srt <text_or_file> <duration_sec> <out.srt> | burn <in.mp4> <subs.srt> <out.mp4>")
        sys.exit(1)
