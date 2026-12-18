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
