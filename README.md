# Raagam · రాగం · ராகம்

An Android app for AI songs with human-like singing, in **Telugu and Tamil only**.

- Write a song idea (AI writes the lyrics), or give your own lyrics
- Pick a style (melody, folk, kuthu/mass, bhakti, love, sad), a voice (female, male, duet) and a length
- **Raagam Server** (our own, free): open-source ACE-Step 1.5 on a free Kaggle GPU. Setup: [server/README.md](server/README.md)
- Optional paid engines: **ModelsLab** (Telugu `te` and Tamil `ta` supported) and **ElevenLabs Music v2**
- Play songs inside the app, keep them in "My songs", save MP3s to `Music/Raagam`

## API keys

Raagam Server needs only the URL and key its notebook prints. ModelsLab and ElevenLabs are paid services. Add your key in the app (bottom of the screen). It is stored only on the phone.

- ModelsLab: https://modelslab.com/dashboard/api-keys
- ElevenLabs: https://elevenlabs.io/app/settings/api-keys (music API needs a paid plan)

## Build

Every push to `main` builds an APK with GitHub Actions and publishes it under **Releases** as `Raagam-1.0.N.apk`.
All builds are signed with the same key (`app/raagam.jks`), so a new APK installs over the old one.

## Code

- `app/src/main/assets/index.html`: the whole UI (WebView)
- `app/src/main/java/.../MainActivity.java`: API calls, MP3 saving, playback, key storage
