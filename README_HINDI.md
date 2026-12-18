# H4X Complete = App (Termux + H4X) + Admin Panel

Folders
- H4X-Termux/   : poora Android project (asli Termux + H4X voice assistant + license/block system)
- admin-panel/  : index.html (admin panel), firestore.rules (security), firebase.json

## Setup (sab phone se ho sakta hai)
1. console.firebase.google.com -> naya project banao.
2. Build > Authentication > Sign-in method: "Anonymous" aur "Google" ON karo.
3. Build > Firestore Database > Create (production mode).
4. Firestore > Rules: admin-panel/firestore.rules ka text paste karo. YOUR_ADMIN_EMAIL@gmail.com ki jagah apna Gmail (chhote akshar) likho. Publish.
5. Project settings > Add app > Android: package name `com.termux` -> google-services.json download karo -> H4X-Termux/app/ folder mein rakho.
   (Jab tak yeh file nahi hogi, app bina license check ke normal chalega.)
6. Project settings > Add app > Web -> milne wala firebaseConfig admin-panel/index.html mein paste karo, aur ADMIN_EMAIL bhi bharo.
7. admin-panel/index.html ko online rakho (GitHub Pages / Netlify / Firebase Hosting) aur us domain ko
   Authentication > Settings > Authorized domains mein jodo.
8. Panel kholo, Google se login, Settings tab mein dam/update/notice bharke Save karo. Pehli baar Save karne par `config/app` ban jata hai.
9. App build karo (./gradlew assembleDebug). Pehli baar app khulne par user ka record Users list mein aa jata hai.

## Panel se kya hota hai
- Block / Unblock (turant lagu; app ki screen "Access band hai" ho jati hai, voice session bhi nahi chalta)
- Pro +1 mahina (Rs 450 jaisa jo aap rakhein), +1 saal, Lifetime, Free
- requirePro ON karo -> Free users ko paywall dikhta hai (dam config se aate hain, app dobara build nahi karna)
- Naya update: minVersionCode badhao + apkUrl daalo -> purane app band, "Update" button dikhta hai
  (Naya APK banate waqt app/build.gradle mein versionCode badhana zaroori hai; abhi 118.)

## Security
- Admin ka koi secret app ya panel mein nahi hai. Firebase config public hota hai; asli tala firestore.rules hai.
- User sirf lastSeen/appVersion/deviceName badal sakta hai. plan/status/expiry sirf aapka verified Gmail badal sakta hai.
- Block aur plan device-ID par hain (ANDROID_ID ka hash), isliye app data clear karne se block nahi hat'ta.
- Apne Google account par 2-step verification zaroor ON rakho.
- Seema: Termux GPLv3 hai, source khula rahta hai; koi expert app se check hata kar naya APK bana sakta hai.
  Yeh tala aam users ke liye hai. Pakka tala tab banta hai jab koi zaroori cheez server se aaye (jaise Gemini proxy).
- Signing key badli (ya uninstall + alag key se install) to ANDROID_ID badal jata hai aur naya record banega.

## Awaaz
Voice/Gemini Live ka code jaisa tha waisa hi hai (male/female voice aur Hindi verbs ka match same). Sirf session shuru hone se pehle license check hota hai.
