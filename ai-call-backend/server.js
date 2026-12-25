'use strict';

require('dotenv').config();
const fs = require('fs');
const path = require('path');
const http = require('http');
const express = require('express');
const WebSocket = require('ws');

const PORT = Number(process.env.PORT || 3000);
const GEMINI_API_KEY = (process.env.GEMINI_API_KEY || '').trim();
const API_BEARER_TOKEN = (process.env.API_BEARER_TOKEN || '').trim();
const PUBLIC_BASE_URL = (process.env.PUBLIC_BASE_URL || '').trim().replace(/\/+$/, '');
const OWNER_NAME = (process.env.OWNER_NAME || 'owner').trim();
const LANGUAGE = (process.env.LANGUAGE || 'Hindi/Hinglish').trim();
const GEMINI_LIVE_MODEL = process.env.GEMINI_LIVE_MODEL || 'models/gemini-3.1-flash-live-preview';
const GEMINI_SUMMARY_MODEL = process.env.GEMINI_SUMMARY_MODEL || 'gemini-2.5-flash';
const VOICE_NAME = process.env.VOICE_NAME || 'Kore';

const DATA_FILE = path.join(__dirname, 'calls.json');

function loadCalls() {
  try {
    return JSON.parse(fs.readFileSync(DATA_FILE, 'utf8'));
  } catch {
    return [];
  }
}

function saveCalls(calls) {
  try {
    fs.writeFileSync(DATA_FILE, JSON.stringify(calls.slice(0, 200), null, 2));
  } catch (err) {
    console.error('Failed to save calls.json:', err.message);
  }
}

// --- G.711 mu-law <-> linear PCM16 audio codecs ---
const MULAW_BIAS = 0x84;
const MULAW_CLIP = 32635;

function muLawDecodeSample(mu) {
  let u = (~mu) & 0xff;
  const sign = u & 0x80;
  const exponent = (u >> 4) & 0x07;
  const mantissa = u & 0x0f;
  let sample = ((mantissa << 3) + MULAW_BIAS) << exponent;
  sample -= MULAW_BIAS;
  return sign ? -sample : sample;
}

function muLawEncodeSample(pcm) {
  let sample = Math.max(-MULAW_CLIP, Math.min(MULAW_CLIP, pcm | 0));
  let sign = 0;
  if (sample < 0) {
    sign = 0x80;
    sample = -sample;
  }
  sample += MULAW_BIAS;
  let exponent = 7;
  for (let expMask = 0x4000; (sample & expMask) === 0 && exponent > 0; exponent--, expMask >>= 1) {}
  const mantissa = (sample >> (exponent + 3)) & 0x0f;
  return (~(sign | (exponent << 4) | mantissa)) & 0xff;
}

/** Upsample 8 kHz mu-law Buffer -> 16 kHz mono PCM16 Buffer (2x linear interpolation). */
function muLaw8kToPcm16k(muBuf) {
  const n = muBuf.length;
  const out = Buffer.alloc(n * 4);
  let prev = 0;
  for (let i = 0; i < n; i++) {
    const cur = muLawDecodeSample(muBuf[i]);
    const mid = (i === 0 ? cur : ((prev + cur) >> 1));
    out.writeInt16LE(mid, i * 4);
    out.writeInt16LE(cur, i * 4 + 2);
    prev = cur;
  }
  return out;
}

/** Downsample 24 kHz mono PCM16 Buffer -> 8 kHz mu-law Buffer (3:1 averaging). */
function pcm24kToMuLaw8k(pcmBuf) {
  const samples = Math.floor(pcmBuf.length / 2);
  const outLen = Math.floor(samples / 3);
  const out = Buffer.alloc(outLen);
  for (let i = 0; i < outLen; i++) {
    const s0 = pcmBuf.readInt16LE((i * 3) * 2);
    const s1 = pcmBuf.readInt16LE((i * 3 + 1) * 2);
    const s2 = pcmBuf.readInt16LE((i * 3 + 2) * 2);
    const avg = Math.round((s0 + s1 + s2) / 3);
    out[i] = muLawEncodeSample(avg);
  }
  return out;
}

async function generateCallSummary(callerNumber, transcriptText) {
  if (!GEMINI_API_KEY || !transcriptText.trim()) {
    return transcriptText.trim()
      ? 'Call ended (summary unavailable without GEMINI_API_KEY).'
      : 'Caller hung up before speaking.';
  }
  const url = `https://generativelanguage.googleapis.com/v1beta/models/${GEMINI_SUMMARY_MODEL}:generateContent?key=${encodeURIComponent(GEMINI_API_KEY)}`;
  const prompt = [
    `You screened an incoming phone call from ${callerNumber} for ${OWNER_NAME}.`,
    `Write a concise 1-2 sentence summary in ${LANGUAGE} stating who called, what they wanted, and any callback/action needed.`,
    'Transcript:',
    transcriptText.slice(0, 6000)
  ].join('\n');

  try {
    const resp = await fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        contents: [{ parts: [{ text: prompt }] }]
      })
    });
    if (!resp.ok) return 'Call completed (summary API error).';
    const json = await resp.json();
    const text = json?.candidates?.[0]?.content?.parts?.[0]?.text || '';
    return text.trim() || 'Call completed.';
  } catch (err) {
    console.error('Summary error:', err.message);
    return 'Call completed (summary failed).';
  }
}

function escapeXml(str) {
  return String(str)
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&apos;');
}

const app = express();
app.use(express.urlencoded({ extended: false }));
app.use(express.json());

// Pending caller metadata keyed by CallSid (sent by Twilio webhook before WS opens)
const callMeta = new Map();

app.get('/health', (_req, res) => {
  res.json({
    ok: true,
    geminiConfigured: Boolean(GEMINI_API_KEY),
    callsStored: loadCalls().length
  });
});

// Auth-protected endpoint polled by the Android app (CallSummaryStore.kt)
app.get('/api/calls', (req, res) => {
  if (API_BEARER_TOKEN) {
    const auth = req.headers.authorization || '';
    if (auth !== `Bearer ${API_BEARER_TOKEN}`) {
      return res.status(401).json({ error: 'unauthorized' });
    }
  }
  const since = Number(req.query.since || 0);
  const calls = loadCalls().filter((c) => Number(c.timestampMs || 0) > since);
  res.json({ ok: true, calls });
});

// Twilio incoming voice webhook -> starts bidirectional Media Stream
app.post('/twilio/voice', (req, res) => {
  const callSid = String(req.body.CallSid || `call_${Date.now()}`);
  const from = String(req.body.From || 'Unknown');
  const callerName = String(req.body.CallerName || '').trim();
  callMeta.set(callSid, { callSid, from, callerName, startedAt: Date.now() });

  const base = PUBLIC_BASE_URL || `https://${req.headers.host}`;
  const wsBase = base.replace(/^https:/i, 'wss:').replace(/^http:/i, 'ws:');
  const streamUrl = `${wsBase}/twilio/media`;

  const twiml = `<?xml version="1.0" encoding="UTF-8"?>
<Response>
  <Connect>
    <Stream url="${escapeXml(streamUrl)}">
      <Parameter name="callSid" value="${escapeXml(callSid)}" />
      <Parameter name="from" value="${escapeXml(from)}" />
      <Parameter name="callerName" value="${escapeXml(callerName)}" />
    </Stream>
  </Connect>
</Response>`;

  res.type('text/xml').send(twiml);
});

const server = http.createServer(app);
const wss = new WebSocket.Server({ server, path: '/twilio/media' });

wss.on('connection', (twilioWs) => {
  let streamSid = null;
  let callSid = `call_${Date.now()}`;
  let callerNumber = 'Unknown';
  let callerName = '';
  let geminiWs = null;
  let geminiReady = false;
  let closed = false;
  const transcriptLines = [];

  function openGemini() {
    if (!GEMINI_API_KEY) {
      console.error('Missing GEMINI_API_KEY');
      twilioWs.close();
      return;
    }
    const wsUrl = `wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=${encodeURIComponent(GEMINI_API_KEY)}`;
    geminiWs = new WebSocket(wsUrl);

    geminiWs.on('open', () => {
      const sysPrompt = [
        `You are Sara, ${OWNER_NAME}'s polite, natural AI phone assistant answering an incoming call from ${callerName || callerNumber}.`,
        `Speak warmly and concisely in ${LANGUAGE} (matching the caller's language).`,
        `Start immediately by greeting the caller, telling them ${OWNER_NAME} is unavailable right now, and asking who is calling and what message to pass on.`,
        'Listen carefully, ask at most 1-2 short follow-up questions if needed (like callback time or urgency), thank them, and keep answers brief.'
      ].join('\n');

      const setup = {
        setup: {
          model: GEMINI_LIVE_MODEL,
          generationConfig: {
            responseModalities: ['AUDIO'],
            speechConfig: {
              voiceConfig: {
                prebuiltVoiceConfig: { voiceName: VOICE_NAME }
              }
            },
            thinkingConfig: { thinkingLevel: 'MINIMAL' }
          },
          systemInstruction: { parts: [{ text: sysPrompt }] },
          inputAudioTranscription: {},
          outputAudioTranscription: {}
        }
      };
      geminiWs.send(JSON.stringify(setup));
    });

    geminiWs.on('message', (data) => {
      let msg;
      try {
        msg = JSON.parse(data.toString());
      } catch {
        return;
      }
      if (msg.setupComplete) {
        geminiReady = true;
        // Trigger immediate polite greeting so caller never hears awkward silence
        geminiWs.send(JSON.stringify({
          realtimeInput: { text: 'The call just connected. Greet the caller now and ask who is calling and how you can pass their message.' }
        }));
      }
      const sc = msg.serverContent;
      if (!sc) return;

      if (sc.interrupted && streamSid && twilioWs.readyState === WebSocket.OPEN) {
        twilioWs.send(JSON.stringify({ event: 'clear', streamSid }));
      }
      if (sc.inputTranscription?.text) {
        transcriptLines.push(`Caller: ${sc.inputTranscription.text.trim()}`);
      }
      if (sc.outputTranscription?.text) {
        transcriptLines.push(`AI: ${sc.outputTranscription.text.trim()}`);
      }
      const parts = sc.modelTurn?.parts || [];
      for (const p of parts) {
        const mime = p.inlineData?.mimeType || '';
        const b64 = p.inlineData?.data || '';
        if (mime.startsWith('audio/pcm') && b64 && streamSid && twilioWs.readyState === WebSocket.OPEN) {
          const pcm24 = Buffer.from(b64, 'base64');
          const muLaw8 = pcm24kToMuLaw8k(pcm24);
          if (muLaw8.length > 0) {
            twilioWs.send(JSON.stringify({
              event: 'media',
              streamSid,
              media: { payload: muLaw8.toString('base64') }
            }));
          }
        }
      }
    });

    geminiWs.on('error', (err) => console.error('Gemini WS error:', err.message));
  }

  async function finalizeCall() {
    if (closed) return;
    closed = true;
    try { geminiWs?.close(); } catch {}
    const transcript = transcriptLines.join('\n').trim();
    const summary = await generateCallSummary(callerName || callerNumber, transcript);
    const record = {
      id: callSid,
      callerNumber,
      callerName: callerName || callerNumber,
      timestampMs: Date.now(),
      status: 'completed',
      summary,
      transcript
    };
    const calls = loadCalls().filter((c) => c.id !== callSid);
    calls.unshift(record);
    saveCalls(calls);
    callMeta.delete(callSid);
    console.log('Saved call summary:', record.id, record.summary);
  }

  twilioWs.on('message', (raw) => {
    let evt;
    try {
      evt = JSON.parse(raw.toString());
    } catch {
      return;
    }
    if (evt.event === 'start') {
      streamSid = evt.start?.streamSid || null;
      const params = evt.start?.customParameters || {};
      callSid = params.callSid || evt.start?.callSid || callSid;
      const saved = callMeta.get(callSid);
      callerNumber = params.from || saved?.from || callerNumber;
      callerName = params.callerName || saved?.callerName || '';
      openGemini();
    } else if (evt.event === 'media' && geminiReady && geminiWs?.readyState === WebSocket.OPEN) {
      const muBuf = Buffer.from(evt.media.payload, 'base64');
      const pcm16 = muLaw8kToPcm16k(muBuf);
      geminiWs.send(JSON.stringify({
        realtimeInput: {
          audio: {
            mimeType: 'audio/pcm;rate=16000',
            data: pcm16.toString('base64')
          }
        }
      }));
    } else if (evt.event === 'stop') {
      finalizeCall();
    }
  });

  twilioWs.on('close', finalizeCall);
  twilioWs.on('error', (err) => {
    console.error('Twilio WS error:', err.message);
    finalizeCall();
  });
});

server.listen(PORT, () => {
  console.log(`Sara AI Call Backend listening on port ${PORT}`);
});
