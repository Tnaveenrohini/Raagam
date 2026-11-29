# Raagam · రాగం · ராகம்

An Android app for AI songs with human-like singing, in **Telugu and Tamil only**. No API keys, no paid services.

- Write a song idea (AI writes the lyrics), or give your own lyrics
- Pick a style (melody, folk, kuthu/mass, bhakti, love, sad) and a length
- **Voice Library**: 10 built-in Raagam voices with ▶ previews, plus **your own voices** (upload MP3s, train once, the trained voice is kept on the phone and restored to a new server automatically)
- Suno-style tools on any song: **Extend**, **Cover / Remix** (new style or voice), **Replace section**, **Stems** (vocals + music), **Instrumental** mode, **AI lyrics**, ♥ Like, Rename
- Play songs in the app, keep them in "My songs", save MP3s to `Music/Raagam`

## Raagam Server

Songs are made on our own server: open-source ACE-Step 1.5 (songs) + Applio RVC (your voice) on a free Kaggle GPU.
Setup: [server/README.md](server/README.md). The notebook shows a **Connect** button that opens the app and links it, no typing.

## Build

Every push to `main` builds an APK with GitHub Actions and publishes it under **Releases** as `Raagam-1.0.N.apk`.
All builds are signed with the same key (`app/raagam.jks`), so a new APK installs over the old one.

## Code

- `app/src/main/assets/index.html`: the whole UI (WebView)
- `app/src/main/java/.../MainActivity.java`: server calls, MP3 saving, playback, voice upload/backup, `raagam://connect` link
- `server/raagam_gateway.py`: our FastAPI server (ACE-Step pass-through, `/voice/*`, `/upload`, `/stems`, `/lyrics`)
- `server/raagam_server.ipynb`: Kaggle notebook that installs and runs everything
