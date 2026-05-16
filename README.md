# Condense

Android app that summarizes news/blog articles via Chrome share sheet.

## Stack
- Android: Kotlin + Jetpack Compose + Material 3
- Auth: Firebase Auth (Google Sign-In via Credential Manager)
- Storage: Firestore (per-user entries + shared summary cache)
- Backend: Firebase Cloud Functions (Node 20)
- Extraction: Mozilla Readability + jsdom
- LLM: NVIDIA NIM (`openai/gpt-oss-120b`)

## Flow
1. User shares URL from Chrome → `ShareActivity` (translucent)
2. Bottom sheet appears over the article with a "Summarizing..." spinner
3. App calls Cloud Function `condense(url)` — function checks `summaries/{urlHash}` cache, else fetches HTML → Readability → NIM → writes cache
4. App writes user entry under `users/{uid}/entries/{id}` pointing at the cached summary
5. Sheet renders 3–4 sentence TL;DR
6. Tap sheet → opens Condense main app at that entry
7. Back from app → returns to Chrome tab

## Cost-savers
- Shared summary cache keyed by URL hash — repeat URLs cost 0 NIM calls
- 50 condenses/day/user rate limit in the function
- Min instances = 0 (cold starts OK for this UX)

## Setup
See `docs/SETUP.md`.
