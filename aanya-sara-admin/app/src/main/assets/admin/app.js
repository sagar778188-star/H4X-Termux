const STORAGE_KEY = 'aanya.admin.config.v1';
const OWNER_DEVICE_ID = 'realme_RMX3830_049d27a64ca4e5bd';
const OWNER_LIFETIME_MS = 4102444800000; // 2099-12-31T00:00:00Z

const DEFAULT_CONFIG = {
  databaseUrl: 'https://aianaya-default-rtdb.firebaseio.com',
  apiKey: 'AIzaSyBuJzyBlVzCe7dVEnGIEMHMslM2U2If80c',
  authMode: 'auto', // 'auto' | 'email' | 'token'
  email: '',
  password: '',
  secretToken: '',
  idToken: '',
  refreshToken: '',
  tokenExpiresAt: 0,
  defaultLockMsg: 'Your access has been paused by Admin. Contact Sagar to unlock.',
};

let config = loadConfig();
let devicesMap = {};
let activeFilter = 'all';
let searchQuery = '';
let sseSource = null;
let pollTimer = null;
let editingDeviceId = null;
let pendingDeleteId = null;

const $ = (id) => document.getElementById(id);

function loadConfig() {
  try {
    const raw = localStorage.getItem(STORAGE_KEY);
    if (!raw) return { ...DEFAULT_CONFIG };
    return { ...DEFAULT_CONFIG, ...JSON.parse(raw) };
  } catch {
    return { ...DEFAULT_CONFIG };
  }
}

function saveConfig() {
  try {
    localStorage.setItem(STORAGE_KEY, JSON.stringify(config));
  } catch {
    // ignore storage errors
  }
}

function normalizeDbUrl(url) {
  return String(url || '').trim().replace(/\/+$/, '');
}

function showToast(msg) {
  const el = $('toast');
  el.textContent = msg;
  el.classList.remove('hidden');
  clearTimeout(showToast._t);
  showToast._t = setTimeout(() => el.classList.add('hidden'), 2600);
}

function setConnState(state, text) {
  const dot = $('connDot');
  dot.className = 'dot' + (state === 'live' ? ' live' : state === 'err' ? ' err' : '');
  $('connText').textContent = text;
}

function showBanner(msg) {
  $('alertBannerText').textContent = msg;
  $('alertBanner').classList.remove('hidden');
}

function hideBanner() {
  $('alertBanner').classList.add('hidden');
}

// ---------------- Auth ----------------

async function signInWithEmail(email, password) {
  const apiKey = String(config.apiKey || '').trim();
  if (!apiKey) throw new Error('Firebase Web API Key is required for Email login.');
  const res = await fetch(
    `https://identitytoolkit.googleapis.com/v1/accounts:signInWithPassword?key=${encodeURIComponent(apiKey)}`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ email, password, returnSecureToken: true }),
    }
  );
  const data = await res.json();
  if (!res.ok) {
    throw new Error(data?.error?.message || `Auth failed (${res.status})`);
  }
  config.idToken = data.idToken || '';
  config.refreshToken = data.refreshToken || '';
  config.tokenExpiresAt = Date.now() + (Number(data.expiresIn || 3600) - 120) * 1000;
  saveConfig();
  return config.idToken;
}

async function signInAnonymously() {
  const apiKey = String(config.apiKey || '').trim();
  if (!apiKey) return '';
  const res = await fetch(
    `https://identitytoolkit.googleapis.com/v1/accounts:signUp?key=${encodeURIComponent(apiKey)}`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ returnSecureToken: true }),
    }
  );
  if (!res.ok) return '';
  const data = await res.json();
  config.idToken = data.idToken || '';
  config.refreshToken = data.refreshToken || '';
  config.tokenExpiresAt = Date.now() + (Number(data.expiresIn || 3600) - 120) * 1000;
  saveConfig();
  return config.idToken;
}

async function refreshIdTokenIfNeeded() {
  if (!config.refreshToken || !config.apiKey) return '';
  if (config.idToken && Date.now() < (config.tokenExpiresAt || 0)) {
    return config.idToken;
  }
  const res = await fetch(
    `https://securetoken.googleapis.com/v1/token?key=${encodeURIComponent(config.apiKey.trim())}`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/x-www-form-urlencoded' },
      body: `grant_type=refresh_token&refresh_token=${encodeURIComponent(config.refreshToken)}`,
    }
  );
  if (!res.ok) return '';
  const data = await res.json();
  config.idToken = data.id_token || '';
  config.refreshToken = data.refresh_token || config.refreshToken;
  config.tokenExpiresAt = Date.now() + (Number(data.expires_in || 3600) - 120) * 1000;
  saveConfig();
  return config.idToken;
}

async function getAuthToken() {
  if (config.authMode === 'token') {
    return String(config.secretToken || '').trim();
  }
  if (config.authMode === 'email') {
    if (config.idToken && Date.now() < (config.tokenExpiresAt || 0)) {
      return config.idToken;
    }
    if (config.refreshToken) {
      const refreshed = await refreshIdTokenIfNeeded();
      if (refreshed) return refreshed;
    }
    if (config.email && config.password) {
      return await signInWithEmail(config.email, config.password);
    }
    throw new Error('Enter Admin Email & Password in Settings.');
  }
  // auto mode: return cached token if present, otherwise empty (tries open RTDB first)
  if (config.idToken && Date.now() < (config.tokenExpiresAt || 0)) {
    return config.idToken;
  }
  return '';
}

function buildUrl(path, token) {
  const base = normalizeDbUrl(config.databaseUrl);
  const cleanPath = path.startsWith('/') ? path : `/${path}`;
  const url = `${base}${cleanPath}.json`;
  return token ? `${url}?auth=${encodeURIComponent(token)}` : url;
}

// ---------------- Firebase RTDB Operations ----------------

async function fetchAllDevices() {
  const base = normalizeDbUrl(config.databaseUrl);
  if (!base) {
    setConnState('err', 'No DB URL');
    showBanner('Firebase Database URL is empty.');
    return;
  }

  try {
    let token = await getAuthToken();
    let res = await fetch(buildUrl('/devices', token));

    if (res.status === 401 && config.authMode === 'auto') {
      token = await signInAnonymously();
      if (token) {
        res = await fetch(buildUrl('/devices', token));
      }
    } else if (res.status === 401 && config.authMode === 'email' && config.email && config.password) {
      token = await signInWithEmail(config.email, config.password);
      res = await fetch(buildUrl('/devices', token));
    }

    if (!res.ok) {
      const errText = await res.text();
      setConnState('err', `HTTP ${res.status}`);
      showBanner(`Firebase error (${res.status}): Check RTDB rules or Auth in Settings.`);
      console.warn('RTDB fetch error:', errText);
      return;
    }

    hideBanner();
    const data = await res.json();
    devicesMap = (data && typeof data === 'object') ? data : {};
    renderAll();
    startRealtimeSse(token);
  } catch (err) {
    setConnState('err', 'Offline');
    showBanner(err.message || 'Failed to connect to Firebase.');
  }
}

function startRealtimeSse(token) {
  stopRealtimeSse();
  const base = normalizeDbUrl(config.databaseUrl);
  if (!base || typeof EventSource === 'undefined') return;

  const url = buildUrl('/devices', token);
  try {
    sseSource = new EventSource(url);
    sseSource.onopen = () => {
      setConnState('live', 'Live SSE');
      hideBanner();
    };
    sseSource.addEventListener('put', (e) => handleSseEvent('put', e.data));
    sseSource.addEventListener('patch', (e) => handleSseEvent('patch', e.data));
    sseSource.onerror = () => {
      setConnState('warn', 'Reconnecting…');
      // Fallback poll every 15s while SSE reconnects
      if (!pollTimer) {
        pollTimer = setInterval(() => fetchAllDevices(), 15000);
      }
    };
  } catch {
    setConnState('warn', 'Polling');
  }
}

function stopRealtimeSse() {
  if (sseSource) {
    sseSource.close();
    sseSource = null;
  }
  if (pollTimer) {
    clearInterval(pollTimer);
    pollTimer = null;
  }
}

function handleSseEvent(type, raw) {
  try {
    const payload = JSON.parse(raw);
    const path = payload.path || '/';
    const data = payload.data;

    if (path === '/') {
      if (type === 'put') {
        devicesMap = (data && typeof data === 'object') ? data : {};
      } else if (type === 'patch' && data && typeof data === 'object') {
        Object.assign(devicesMap, data);
      }
    } else {
      const parts = path.replace(/^\/+/, '').split('/');
      const devId = parts[0];
      if (!devId) return;

      if (parts.length === 1) {
        if (data === null) {
          delete devicesMap[devId];
        } else if (type === 'put') {
          devicesMap[devId] = data;
        } else if (type === 'patch') {
          devicesMap[devId] = { ...(devicesMap[devId] || {}), ...data };
        }
      } else if (parts.length === 2) {
        const field = parts[1];
        if (!devicesMap[devId]) devicesMap[devId] = { deviceId: devId };
        if (data === null) {
          delete devicesMap[devId][field];
        } else {
          devicesMap[devId][field] = data;
        }
      }
    }
    setConnState('live', 'Live SSE');
    renderAll();
  } catch {
    // ignore malformed SSE frame
  }
}

async function patchDevice(deviceId, updates) {
  const token = await getAuthToken();
  const res = await fetch(buildUrl(`/devices/${encodeURIComponent(deviceId)}`, token), {
    method: 'PATCH',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(updates),
  });
  if (!res.ok) {
    throw new Error(`Update failed (${res.status})`);
  }
  devicesMap[deviceId] = { ...(devicesMap[deviceId] || { deviceId }), ...updates };
  renderAll();
}

async function deleteDevice(deviceId) {
  const token = await getAuthToken();
  const res = await fetch(buildUrl(`/devices/${encodeURIComponent(deviceId)}`, token), {
    method: 'DELETE',
  });
  if (!res.ok) {
    throw new Error(`Delete failed (${res.status})`);
  }
  delete devicesMap[deviceId];
  renderAll();
}

// ---------------- Helpers & Formatting ----------------

function classifyDevice(dev, now = Date.now()) {
  const id = dev.deviceId || '';
  if (dev.status === 'owner' || id === OWNER_DEVICE_ID) return 'owner';
  const active = Boolean(dev.active);
  const expiry = Number(dev.expiryTimestampMs || 0);
  if (!active) return expiry > 0 ? 'blocked' : 'pending';
  if (expiry <= 0) return 'pending';
  if (expiry <= now) return 'expired';
  return 'active';
}

function isDeviceOnline(dev, now = Date.now()) {
  if (!dev.online) return false;
  const seen = Number(dev.lastSeenAtMs || 0);
  return seen <= 0 || now - seen < 120000;
}

function formatRelative(ms) {
  if (!ms || ms <= 0) return 'Never';
  const diff = Date.now() - ms;
  if (diff < 60000) return 'Just now';
  if (diff < 3600000) return `${Math.floor(diff / 60000)}m ago`;
  if (diff < 86400000) return `${Math.floor(diff / 3600000)}h ago`;
  return `${Math.floor(diff / 86400000)}d ago`;
}

function formatRemaining(expiryMs) {
  if (!expiryMs || expiryMs <= 0) return 'No plan';
  if (expiryMs >= OWNER_LIFETIME_MS) return 'Lifetime';
  const diff = expiryMs - Date.now();
  if (diff <= 0) return 'Expired';
  const days = Math.floor(diff / 86400000);
  const hours = Math.floor((diff % 86400000) / 3600000);
  if (days > 0) return `${days}d ${hours}h left`;
  const mins = Math.floor((diff % 3600000) / 60000);
  return `${hours}h ${mins}m left`;
}

function toLocalDatetimeValue(ms) {
  if (!ms || ms <= 0) return '';
  const d = new Date(ms);
  const pad = (n) => String(n).padStart(2, '0');
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`;
}

function esc(str) {
  return String(str ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}

// ---------------- Rendering ----------------

function renderAll() {
  const now = Date.now();
  const list = Object.entries(devicesMap)
    .filter(([, v]) => v && typeof v === 'object')
    .map(([key, v]) => ({ ...v, deviceId: v.deviceId || key }));

  // KPIs
  let onlineCount = 0;
  let activeCount = 0;
  let pendingCount = 0;

  for (const d of list) {
    if (isDeviceOnline(d, now)) onlineCount++;
    const cls = classifyDevice(d, now);
    if (cls === 'active' || cls === 'owner') activeCount++;
    if (cls === 'pending') pendingCount++;
  }

  $('kpiTotal').textContent = String(list.length);
  $('kpiOnline').textContent = String(onlineCount);
  $('kpiActive').textContent = String(activeCount);
  $('kpiPending').textContent = String(pendingCount);

function isSaraDevice(dev) {
  const ver = String(dev.appVersion || '').trim();
  const app = String(dev.appName || '').toLowerCase();
  return app.includes('sara') || app.includes('termux') || ver.startsWith('0.16') || ver.startsWith('0.15') || ver.startsWith('0.14');
}

  // Filter & Search
  const q = searchQuery.trim().toLowerCase();
  const filtered = list
    .filter((d) => {
      const cls = classifyDevice(d, now);
      if (activeFilter === 'online' && !isDeviceOnline(d, now)) return false;
      if (activeFilter === 'sara' && !isSaraDevice(d)) return false;
      if (activeFilter !== 'all' && activeFilter !== 'online' && activeFilter !== 'sara' && cls !== activeFilter) return false;
      if (!q) return true;
      const hay = `${d.userName || ''} ${d.model || ''} ${d.manufacturer || ''} ${d.deviceId || ''} ${d.appVersion || ''}`.toLowerCase();
      return hay.includes(q);
    })
    .sort((a, b) => (Number(b.lastSeenAtMs || 0) - Number(a.lastSeenAtMs || 0)));

  const container = $('deviceList');
  if (filtered.length === 0) {
    container.innerHTML = `<div class="empty-state">No devices match this filter.</div>`;
    return;
  }

  container.innerHTML = filtered.map((d) => {
    const cls = classifyDevice(d, now);
    const on = isDeviceOnline(d, now);
    const name = d.userName && d.userName.trim() ? d.userName.trim() : 'Unnamed User';
    const badgeLabel = cls === 'owner' ? 'OWNER VIP' : cls.toUpperCase();
    const isActive = cls === 'active' || cls === 'owner';
    const appTag = isSaraDevice(d) ? 'SARA' : 'AANYA';
    const appTagColor = isSaraDevice(d) ? '#22d3ee' : '#c084fc';

    return `
      <article class="device-card" data-id="${esc(d.deviceId)}">
        <div class="card-top">
          <div>
            <div class="user-title">
              <span class="online-dot ${on ? 'on' : ''}"></span>
              <span>${esc(name)}</span>
              <span style="font-size:10px;font-weight:700;padding:2px 6px;border-radius:99px;background:rgba(255,255,255,0.08);color:${appTagColor};margin-left:4px;">${appTag}</span>
            </div>
            <div class="sub-model">${esc(d.model || 'Unknown Model')} · Android ${esc(d.androidVersion || '?')} · v${esc(d.appVersion || '?')}</div>
          </div>
          <span class="badge ${cls}">${badgeLabel}</span>
        </div>

        <div class="device-id-row mono">
          <span>${esc(d.deviceId)}</span>
          <button class="copy-btn" data-action="copy" data-id="${esc(d.deviceId)}">Copy</button>
        </div>

        <div class="card-meta">
          <span>Plan: <strong>${esc(formatRemaining(Number(d.expiryTimestampMs || 0)))}</strong></span>
          <span>Seen: ${esc(formatRelative(Number(d.lastSeenAtMs || 0)))}</span>
        </div>

        <div class="card-actions">
          <button class="btn primary" data-action="manage" data-id="${esc(d.deviceId)}">Manage</button>
          <button class="btn success" data-action="add30" data-id="${esc(d.deviceId)}">+30 Days</button>
          <button class="btn ${isActive ? 'danger' : 'success'}" data-action="toggle" data-id="${esc(d.deviceId)}">
            ${isActive ? 'Block' : 'Activate'}
          </button>
        </div>
      </article>
    `;
  }).join('');
}

// ---------------- Modals ----------------

function openDeviceModal(deviceId) {
  const d = devicesMap[deviceId];
  if (!d) return;
  editingDeviceId = deviceId;

  $('mTitle').textContent = d.userName?.trim() || d.model || 'Device Control';
  $('mDeviceId').textContent = deviceId;
  $('mUserName').value = d.userName || '';
  $('mCustomMsg').value = d.customMessage || config.defaultLockMsg;
  $('mActiveToggle').checked = Boolean(d.active);
  $('mExpiryInput').value = toLocalDatetimeValue(Number(d.expiryTimestampMs || 0));

  $('mMetaGrid').innerHTML = `
    <div><span>Model</span><strong>${esc(d.model || '-')}</strong></div>
    <div><span>Android / App</span><strong>${esc(d.androidVersion || '?')} / v${esc(d.appVersion || '?')}</strong></div>
    <div><span>Registered</span><strong>${esc(formatRelative(Number(d.registeredAtMs || 0)))}</strong></div>
    <div><span>Last Seen</span><strong>${esc(formatRelative(Number(d.lastSeenAtMs || 0)))}</strong></div>
  `;

  $('deviceModal').classList.remove('hidden');
}

function closeDeviceModal() {
  editingDeviceId = null;
  $('deviceModal').classList.add('hidden');
}

function openSettingsModal() {
  $('sDbUrl').value = config.databaseUrl;
  $('sApiKey').value = config.apiKey;
  $('sAuthMode').value = config.authMode;
  $('sEmail').value = config.email;
  $('sPassword').value = config.password;
  $('sSecretToken').value = config.secretToken;
  $('sDefaultMsg').value = config.defaultLockMsg;
  $('sAuthStatus').textContent = config.idToken ? 'Signed in (token cached)' : '';
  updateAuthModeUi();
  $('settingsModal').classList.remove('hidden');
}

function closeSettingsModal() {
  $('settingsModal').classList.add('hidden');
}

function updateAuthModeUi() {
  const mode = $('sAuthMode').value;
  $('sEmailBox').classList.toggle('hidden', mode !== 'email');
  $('sTokenBox').classList.toggle('hidden', mode !== 'token');
}

function openConfirmDelete(deviceId) {
  pendingDeleteId = deviceId;
  const d = devicesMap[deviceId];
  const label = d?.userName?.trim() || d?.model || deviceId;
  $('cText').textContent = `Delete "${label}" from Firebase? The device will re-register as pending if it opens Aanya again.`;
  $('confirmModal').classList.remove('hidden');
}

function closeConfirmDelete() {
  pendingDeleteId = null;
  $('confirmModal').classList.add('hidden');
}

// ---------------- Event Listeners ----------------

$('refreshBtn').addEventListener('click', () => {
  showToast('Refreshing…');
  fetchAllDevices();
});

$('settingsBtn').addEventListener('click', openSettingsModal);
$('alertBannerBtn').addEventListener('click', openSettingsModal);
$('sCloseBtn').addEventListener('click', closeSettingsModal);
$('sAuthMode').addEventListener('change', updateAuthModeUi);

$('sResetBtn').addEventListener('click', () => {
  config = { ...DEFAULT_CONFIG };
  saveConfig();
  openSettingsModal();
  showToast('Defaults restored');
});

$('sSaveBtn').addEventListener('click', async () => {
  config.databaseUrl = normalizeDbUrl($('sDbUrl').value) || DEFAULT_CONFIG.databaseUrl;
  config.apiKey = $('sApiKey').value.trim() || DEFAULT_CONFIG.apiKey;
  config.authMode = $('sAuthMode').value;
  config.email = $('sEmail').value.trim();
  config.password = $('sPassword').value;
  config.secretToken = $('sSecretToken').value.trim();
  config.defaultLockMsg = $('sDefaultMsg').value.trim() || DEFAULT_CONFIG.defaultLockMsg;
  config.idToken = '';
  config.refreshToken = '';
  config.tokenExpiresAt = 0;
  saveConfig();
  closeSettingsModal();
  showToast('Connecting…');
  await fetchAllDevices();
});

$('searchInput').addEventListener('input', (e) => {
  searchQuery = e.target.value;
  renderAll();
});

$('filterRow').addEventListener('click', (e) => {
  const btn = e.target.closest('.chip');
  if (!btn) return;
  activeFilter = btn.dataset.filter;
  document.querySelectorAll('.chip').forEach((c) => c.classList.toggle('active', c === btn));
  renderAll();
});

$('deviceList').addEventListener('click', async (e) => {
  const btn = e.target.closest('[data-action]');
  if (!btn) return;
  const action = btn.dataset.action;
  const id = btn.dataset.id;
  const d = devicesMap[id];
  if (!d) return;

  if (action === 'copy') {
    try {
      await navigator.clipboard.writeText(id);
      showToast('Device ID copied');
    } catch {
      showToast(id);
    }
    return;
  }

  if (action === 'manage') {
    openDeviceModal(id);
    return;
  }

  if (action === 'add30') {
    try {
      const baseMs = Math.max(Date.now(), Number(d.expiryTimestampMs || 0));
      const nextExpiry = baseMs + 30 * 86400000;
      await patchDevice(id, { active: true, status: 'active', expiryTimestampMs: nextExpiry });
      showToast('+30 days activated');
    } catch (err) {
      showToast(err.message);
    }
    return;
  }

  if (action === 'toggle') {
    try {
      const currentlyActive = classifyDevice(d) === 'active' || classifyDevice(d) === 'owner';
      const nextActive = !currentlyActive;
      const updates = {
        active: nextActive,
        status: nextActive ? 'active' : 'blocked',
      };
      if (nextActive && Number(d.expiryTimestampMs || 0) <= Date.now()) {
        updates.expiryTimestampMs = Date.now() + 30 * 86400000;
      }
      await patchDevice(id, updates);
      showToast(nextActive ? 'Device activated' : 'Device blocked');
    } catch (err) {
      showToast(err.message);
    }
  }
});

// Device modal controls
$('mCloseBtn').addEventListener('click', closeDeviceModal);
$('mCancelBtn').addEventListener('click', closeDeviceModal);

document.querySelectorAll('.preset-btn').forEach((btn) => {
  btn.addEventListener('click', () => {
    if (btn.dataset.lifetime) {
      $('mExpiryInput').value = toLocalDatetimeValue(OWNER_LIFETIME_MS);
      $('mActiveToggle').checked = true;
      return;
    }
    const days = Number(btn.dataset.days || 0);
    const currentVal = $('mExpiryInput').value ? new Date($('mExpiryInput').value).getTime() : 0;
    const base = Math.max(Date.now(), isNaN(currentVal) ? 0 : currentVal);
    $('mExpiryInput').value = toLocalDatetimeValue(base + days * 86400000);
    $('mActiveToggle').checked = true;
  });
});

$('mApplyDaysBtn').addEventListener('click', () => {
  const days = Number($('mCustomDays').value || 0);
  if (!days || days <= 0) {
    showToast('Enter number of days (e.g. 7 or 30)');
    return;
  }
  $('mExpiryInput').value = toLocalDatetimeValue(Date.now() + days * 86400000);
  $('mActiveToggle').checked = true;
  showToast(`Plan set to ${days} day(s) from now`);
});

$('mSaveBtn').addEventListener('click', async () => {
  if (!editingDeviceId) return;
  const expiryStr = $('mExpiryInput').value;
  const expiryMs = expiryStr ? new Date(expiryStr).getTime() : 0;
  const active = $('mActiveToggle').checked;
  const updates = {
    userName: $('mUserName').value.trim(),
    customMessage: $('mCustomMsg').value.trim() || config.defaultLockMsg,
    active,
    status: active ? 'active' : (expiryMs > 0 ? 'blocked' : 'pending'),
    expiryTimestampMs: isNaN(expiryMs) ? 0 : expiryMs,
  };
  try {
    await patchDevice(editingDeviceId, updates);
    closeDeviceModal();
    showToast('Device updated');
  } catch (err) {
    showToast(err.message);
  }
});

$('mDeleteBtn').addEventListener('click', () => {
  if (!editingDeviceId) return;
  const id = editingDeviceId;
  closeDeviceModal();
  openConfirmDelete(id);
});

$('cCloseBtn').addEventListener('click', closeConfirmDelete);
$('cCancelBtn').addEventListener('click', closeConfirmDelete);
$('cConfirmBtn').addEventListener('click', async () => {
  if (!pendingDeleteId) return;
  const id = pendingDeleteId;
  closeConfirmDelete();
  try {
    await deleteDevice(id);
    showToast('Device deleted');
  } catch (err) {
    showToast(err.message);
  }
});

// Init
const RECOMMENDED_RULES = JSON.stringify({
  rules: {
    devices: {
      ".read": "auth != null",
      ".write": "auth != null"
    },
    config: {
      ".read": "auth != null",
      ".write": "auth != null"
    }
  }
}, null, 2);

const blockAllBtn = $('blockAllBtn');
if (blockAllBtn) {
  blockAllBtn.addEventListener('click', async () => {
    const targets = Object.entries(devicesMap)
      .filter(([, d]) => d && typeof d === 'object')
      .map(([key, d]) => ({ ...d, deviceId: d.deviceId || key }))
      .filter((d) => d.deviceId && d.deviceId !== OWNER_DEVICE_ID && d.status !== 'owner');
    if (!targets.length) {
      showToast('No non-owner devices to block');
      return;
    }
    let ok = 0;
    for (const d of targets) {
      try {
        await patchDevice(d.deviceId, { active: false, status: 'blocked', customMessage: config.defaultLockMsg });
        ok++;
      } catch {}
    }
    showToast(`Blocked ${ok}/${targets.length} device(s)`);
    fetchAllDevices();
  });
}

const unlockAllBtn = $('unlockAllBtn');
if (unlockAllBtn) {
  unlockAllBtn.addEventListener('click', async () => {
    const targets = Object.entries(devicesMap)
      .filter(([, d]) => d && typeof d === 'object')
      .map(([key, d]) => ({ ...d, deviceId: d.deviceId || key }))
      .filter((d) => d.deviceId);
    if (!targets.length) {
      showToast('No devices found');
      return;
    }
    let ok = 0;
    for (const d of targets) {
      try {
        const exp = Math.max(Number(d.expiryTimestampMs || 0), OWNER_LIFETIME_MS);
        const isOwner = d.deviceId === OWNER_DEVICE_ID || d.status === 'owner';
        await patchDevice(d.deviceId, { active: true, status: isOwner ? 'owner' : 'active', expiryTimestampMs: exp });
        ok++;
      } catch {}
    }
    showToast(`Unlocked ${ok}/${targets.length} device(s)`);
    fetchAllDevices();
  });
}

const copyRulesBtn = $('copyRulesBtn');
if (copyRulesBtn) {
  copyRulesBtn.addEventListener('click', async () => {
    try {
      await navigator.clipboard.writeText(RECOMMENDED_RULES);
      showToast('Firebase RTDB Rules copied!');
    } catch {
      showBanner('Paste in Firebase RTDB Rules: ' + RECOMMENDED_RULES.replace(/\s+/g, ' '));
    }
  });
}

// -------- App Update Broadcast (/config/app.json) --------
async function loadAppUpdateConfig() {
  try {
    const token = await getAuthToken();
    const res = await fetch(buildUrl('/config/app', token));
    if (!res.ok) return;
    const data = await res.json();
    const badge = $('updateStatusBadge');
    if (data && data.updateActive) {
      if (badge) {
        badge.textContent = `LIVE v${data.latestVersion || data.latestVersionCode || '?'}`;
        badge.style.color = '#34d399';
        badge.style.background = 'rgba(52,211,153,0.16)';
      }
      if ($('uVersion')) $('uVersion').value = data.latestVersion || '';
      if ($('uVersionCode')) $('uVersionCode').value = data.latestVersionCode || '';
      if ($('uDownloadUrl')) $('uDownloadUrl').value = data.downloadUrl || '';
      if ($('uMessage')) $('uMessage').value = data.updateMessage || '';
      if ($('uForceToggle')) $('uForceToggle').checked = Boolean(data.forceUpdate);
    } else if (badge) {
      badge.textContent = 'NO ALERT';
      badge.style.color = '#94a3b8';
      badge.style.background = 'rgba(255,255,255,0.08)';
    }
  } catch {}
}

function openUpdateModal() {
  loadAppUpdateConfig();
  $('updateModal')?.classList.remove('hidden');
}
function closeUpdateModal() {
  $('updateModal')?.classList.add('hidden');
}

$('openUpdateBtn')?.addEventListener('click', openUpdateModal);
$('uCloseBtn')?.addEventListener('click', closeUpdateModal);
$('uCancelBtn')?.addEventListener('click', closeUpdateModal);

$('uPushBtn')?.addEventListener('click', async () => {
  const ver = ($('uVersion')?.value || '').trim();
  const code = Number($('uVersionCode')?.value || 0);
  const url = ($('uDownloadUrl')?.value || '').trim();
  const msg = ($('uMessage')?.value || '').trim() || `New update v${ver || code} is ready! Tap Update Now to install.`;
  const force = Boolean($('uForceToggle')?.checked);
  if (!ver && code <= 0) {
    showToast('Enter version or version code');
    return;
  }
  try {
    const token = await getAuthToken();
    const res = await fetch(buildUrl('/config/app', token), {
      method: 'PUT',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        updateActive: true,
        latestVersion: ver || String(code),
        latestVersionCode: code,
        downloadUrl: url,
        updateMessage: msg,
        forceUpdate: force,
        updatedAtMs: Date.now()
      })
    });
    if (!res.ok) throw new Error(`Update push failed (${res.status})`);
    closeUpdateModal();
    showToast('Update alert pushed to all devices!');
    loadAppUpdateConfig();
  } catch (err) {
    showToast(err.message);
  }
});

$('uClearBtn')?.addEventListener('click', async () => {
  try {
    const token = await getAuthToken();
    const res = await fetch(buildUrl('/config/app', token), {
      method: 'PATCH',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ updateActive: false, updatedAtMs: Date.now() })
    });
    if (!res.ok) throw new Error(`Clear failed (${res.status})`);
    closeUpdateModal();
    showToast('Update alert cleared');
    loadAppUpdateConfig();
  } catch (err) {
    showToast(err.message);
  }
});

fetchAllDevices();
loadAppUpdateConfig();
