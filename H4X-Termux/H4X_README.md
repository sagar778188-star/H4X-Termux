# H4X + Termux (ek hi APK)

Is project mein asli Termux (com.termux) ke saath H4X voice assistant `:h4x` module ke roop mein jud gaya hai.
APK ke andar do icon aate hain: "Termux" aur "H4X". H4X bolne par commands usi Termux mein chalata hai (pkg, python, nmap sab).

## Build
    ./gradlew assembleDebug
APK: app/build/outputs/apk/debug/termux-app_apt-android-7-debug_universal.apk

Zaroorat: Android SDK (compileSdk 36), NDK 29.0.14206865, internet (build ke waqt Termux bootstrap GitHub se download hota hai).

## Zaroori baatein
- Package name com.termux hai, isliye phone par pehle se installed Termux (F-Droid/GitHub) ko UNINSTALL karna padega (signing key alag hai). Uska data/files mit jayenge.
- Install ke baad PEHLE "Termux" icon kholo aur setup poora hone do. Uske baad "H4X" icon se bolo.
- targetSdk 28 hai (Termux ki zaroorat), isliye Play Store ke liye nahi, sirf sideload ke liye.
- allow-external-apps ab default true hai (H4X usi app ke andar hai).
- Licence: Termux GPLv3 hai, isliye poora project GPLv3 hai.

Changes: h4x/ module (H4X ka code), TermuxBridge ab in-app Termux pehchanta hai, resources h4x_ prefix se rename.

## v0.126.0 changes
- Voice session no longer stops by itself: idle timeout removed, unlimited-style auto reconnect (12 tries in a row), Gemini session resumption keeps the conversation, and the old-socket-closes-new-session bug is fixed. A 30 s watchdog in the foreground service restarts wake-word listening.
- Wake word "H for X" (plus "hey/ok h for x") added.
- Phone control (Accessibility) made lighter and self-healing. One-time adb command lets the app switch it back on by itself:
  `adb shell pm grant com.termux android.permission.WRITE_SECURE_SETTINGS`
  Without it, a notification opens the Accessibility page in one tap. Toggle: Settings > keep phone control on.
- Coding Agent: say "write code ..." and the floating Agent window opens, streams the code, and has copy / save note buttons. Voice: "copy this", "save it in my note", "close the agent".
- Notes screen (Settings > notes) for everything saved.
- Accounts & agents (Settings > accounts & agents): Sign in with Google (browser opens, you pick the account, it returns to H4X), several accounts with switch / sign out, and a coding-agent picker (gemini / codex-openai / claude). Gemini uses the active Google account, falling back to the API key.
- Google sign-in needs your own OAuth client: Google Cloud Console > Credentials > OAuth client ID > type "Desktop app". Paste its id and secret in Accounts.

## v0.138.0 changes
- Complete **Cyberpunk / Jarvis Neon Dark** UI overhaul:
  - Glowing Arc-Reactor + 3D Fibonacci particle orb with rotating HUD telemetry rings, state-reactive color morphing (cyan / emerald / violet / magenta / amber), and expanding audio shockwaves.
  - Ambient nebula & faint HUD grid backdrop with crisp corner reticles.
  - New lightweight native Canvas icon library (`H4XIcons`) — zero extra APK bloat.
  - Redesigned `HomeScreen` with glass top HUD bar, live reactive equalizer waveform, glowing state pill, rounded glass chat bubbles, floating call control dock, neon gradient send capsule, and upgraded Termux Liquid Glass terminal sheet.
  - Redesigned `SettingsScreen` with hero status card, version badge, live API/Termux/Phone status chips, grouped neon glass cards with tinted icon badges, and animated neon pill toggles.
  - Upgraded `PermissionPromptOverlay` to match the neon glass aesthetic.
- Merged `TradingSkill` (`trade_check` stock buy risk-check tool) from uploaded source into v0.138.0 without losing any v0.137.0 features.
