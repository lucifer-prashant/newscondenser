# Condense — Setup

End-to-end steps from zero → installed APK that shares from Chrome.

## 0. Prereqs

- Android Studio (latest)
- Node 20 + `firebase-tools` (`npm i -g firebase-tools`)
- NVIDIA NIM API key (https://build.nvidia.com — pick `openai/gpt-oss-120b`)
- A Google account

## 1. Firebase project

1. https://console.firebase.google.com → **Add project** → "Condense".
2. **Authentication** → Sign-in method → enable **Google**.
3. **Firestore Database** → Create database → start in production mode.
4. Add an **Android app**:
   - Package name: `com.condense`
   - Debug SHA-1: run `./gradlew signingReport` in `android/`, copy `SHA1` from the debug variant
5. Download `google-services.json`, drop it in `android/app/`.
6. Copy your **Web client ID** from Authentication → Sign-in method → Google → "Web client" → paste into `android/app/src/main/res/values/strings.xml` (`default_web_client_id`).

## 2. Deploy backend

```bash
cd functions
npm install
cd ..
firebase login
firebase use --add        # pick the project
firebase functions:secrets:set NIM_API_KEY    # paste your NVIDIA NIM key
firebase deploy --only firestore:rules,functions
```

## 3. Build the Android app

```bash
cd android
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

## 4. Try it

1. Open Chrome on your phone, find any article (e.g., a Medium post).
2. Tap the browser menu → **Share** → pick **Condense**.
3. First time: tap **Continue with Google** in the bottom sheet.
4. The sheet shows the 3–4 sentence TL;DR. Tap it to open the full Condense app at that entry.
5. Press **Back** — you return to your Chrome tab.

## 5. Notes

- Paywalled articles will fail extraction with a clear error.
- Re-sharing the same URL doesn't re-call NIM (shared `summaries/{urlHash}` cache).
- Rate limit: 50 condenses/user/day, tune in `functions/index.js`.
- To wipe history: long-press an entry (TODO) or delete from Firestore console.

## 6. Cost ballpark (very rough)

- Firestore free tier: 50k reads / 20k writes / 1 GB. Plenty for a personal app.
- Cloud Functions free tier: 2M invocations/month.
- NIM: per-token pricing — gpt-oss-120b is cheap; an average article (~3k input tokens, ~250 output) is well under a cent. Cache absorbs repeats.
