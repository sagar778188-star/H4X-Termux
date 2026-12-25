# Sara AI Call Backend (Equal AI–style Incoming Call Handling)

This lightweight Node.js server connects **Twilio Voice Media Streams** directly to the **Gemini Live API** so incoming forwarded calls are answered in real time with crystal-clear 2-way voice, transcribed, summarized in Hindi/Hinglish, and synced straight back to your Android app (**Settings → AI Call Handling**).

## How it works
1. Someone calls your normal SIM number.
2. **`H4XCallScreeningService`** screens the call on your phone (e.g., `Unknown → AI` or `All → AI`) and cleanly rejects it if it should go to AI.
3. Your carrier's conditional forwarding (**Busy: `*67*<AI_NUMBER>#`**) forwards that call to your **Twilio virtual number**.
4. Twilio calls `POST /twilio/voice` on this server and opens a real-time WebSocket stream to `/twilio/media`.
5. This server bridges **8 kHz μ-law (Twilio) ↔ 16/24 kHz PCM16 (Gemini Live)** in real time, saves the transcript, generates a short summary via `gemini-2.5-flash`, and serves it via `GET /api/calls`.
6. Your Android app syncs `GET /api/calls`, notifies you, and lets Sara read the summary aloud!

## Setup Steps
1. **Get a Twilio phone number** (voice-enabled, with Media Streams).
2. **Deploy this folder** on Render, Railway, Fly.io, or any HTTPS VPS:
   - Copy `.env.example` → `.env` and fill in:
     - `GEMINI_API_KEY` (your own key — never commit `.env`!)
     - `PUBLIC_BASE_URL` (your `https://...` deployed URL)
     - `API_BEARER_TOKEN` (a strong random secret)
     - `OWNER_NAME`, `LANGUAGE`, `VOICE_NAME`
   - Run `npm install && npm start` (or `pnpm install && pnpm start`).
3. **Configure Twilio webhook:**
   - In your Twilio Phone Number → Voice Configuration → **"A call comes in"**:
   - Webhook `POST` → `https://<your-server>/twilio/voice`
4. **Configure the Android app:**
   - Open **Settings → AI Call Handling**.
   - Tap **Caller ID & Screening → Enable** (`ROLE_CALL_SCREENING`).
   - Pick rule: **`Unknown → AI`**, **`All → AI`**, or **`Notify`**.
   - Enter your **Twilio virtual number** and tap **`Busy (*67#)`** (or `No Ans (*61#)` / `All (*21#)` — dial `##002#` anytime to cancel forwarding).
   - Enter your **Backend Server URL** and **`API_BEARER_TOKEN`**, then tap **Sync Summaries Now**.
5. Tap **Tell me** on any call summary to hear Sara tell you who called and what they wanted!

## Notes
- You must use your own Twilio account & virtual number; no API keys or secrets are hardcoded in the repo.
- Check carrier support & charges for conditional call forwarding (`*67#` / `*61#` / `*21#`) on your SIM plan.
