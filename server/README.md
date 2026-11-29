# Raagam Server — మన సొంత పాటల సర్వర్

Raagam Server మన సొంత సర్వర్. ఏ paid API అవసరం లేదు. ఇది open-source **ACE-Step 1.5** మోడల్ (MIT license) ని
**Kaggle free GPU** మీద రన్ చేస్తుంది. Raagam app పాట అడిగితే ఈ సర్వర్ మనిషిలా పాడే గొంతుతో పాట తయారు చేసి పంపుతుంది.

## మొదటిసారి (ఒక్కసారే)

1. ఫోన్ బ్రౌజర్‌లో **kaggle.com** ఓపెన్ చేసి free account తీసుకోండి.
2. **Settings → Phone verification** చేయండి. ఇది లేకపోతే GPU, Internet ఆన్ అవ్వవు.

## ప్రతిసారి సర్వర్ ఆన్ చేయడం

1. Kaggle లో **Create → New Notebook** నొక్కండి.
2. **File → Import Notebook → GitHub** ఎంచుకుని ఈ లింక్ పెట్టండి:
   `https://github.com/Tnaveenrohini/Raagam/blob/main/server/raagam_server.ipynb`
3. కుడి వైపు **Settings** లో **Accelerator = GPU T4** మరియు **Internet = On** పెట్టండి.
4. **Run All** నొక్కండి. మొదటిసారి install + model download కి 15–30 నిమిషాలు పడుతుంది.
5. Cell 2 చివర ఇవి వస్తాయి:
   ```
   Raagam Server URL : https://xxxx.trycloudflare.com
   Raagam Server key : xxxxxxxx
   ```
6. Raagam app లో కిందకి వెళ్లి **Raagam Server URL**, **key** పెట్టి **సేవ్** నొక్కండి.
7. పాట సృష్టించేటప్పుడు ఇంజిన్ **Raagam Server** ఎంచుకోండి.

## నా గొంతు (మీ సొంత గొంతుతో పాటలు)

1. సర్వర్ ఆన్ చేసి app లో URL, key పెట్టండి.
2. App లో **నా గొంతు** సెక్షన్‌లో "ఇది నా సొంత గొంతు" టిక్ చేయండి.
3. **MP3 అప్‌లోడ్** నొక్కి మీ గొంతు రికార్డింగ్స్ ఎంచుకోండి. మొత్తం 5–10 నిమిషాలు ఉండాలి. పాడినవి బెస్ట్, మాట్లాడినవి కూడా పనిచేస్తాయి. Background music ఉన్నా సర్వర్ గొంతు వేరు చేస్తుంది, కానీ శబ్దం లేనివి ఇంకా బాగుంటాయి.
4. **గొంతు నేర్చుకో** నొక్కండి. Training కి 30–90 నిమిషాలు పట్టవచ్చు, ఆ సమయంలో Kaggle ఆన్‌లో ఉంచండి.
5. "మీ గొంతు సిద్ధం ✓" వచ్చాక పాట సృష్టించేటప్పుడు **నా గొంతుతో పాడించు** టిక్ చేయండి.

⚠️ Kaggle session ఆపేస్తే trained గొంతు పోతుంది (working folder clear అవుతుంది). తర్వాతి వెర్షన్‌లో దాన్ని సేవ్ చేసే ఏర్పాటు చేస్తాం.

మీ సొంత గొంతు లేదా అనుమతి ఇచ్చిన వాళ్ల గొంతు మాత్రమే వాడండి. సినిమా సింగర్లు, ప్రముఖుల గొంతులు clone చేయకూడదు.

## గుర్తుంచుకోండి

- Kaggle free GPU వారానికి సుమారు 30 గంటలు ఇస్తుంది. పాటలు అయిపోయాక notebook ఆపేయండి.
- ప్రతిసారి సర్వర్ ఆన్ చేసినప్పుడు కొత్త URL, key వస్తాయి. వాటిని app లో మళ్లీ పెట్టాలి.
- Cell 3 (Keep alive) రన్ అవుతూ ఉన్నంత సేపే సర్వర్ పని చేస్తుంది.
- ఏదైనా error వస్తే notebook లో వచ్చిన log ని Claude కి పంపండి.

## Tech

- Model: [ACE-Step 1.5](https://github.com/ace-step/ACE-Step-1.5): 50+ భాషల lyrics, `vocal_language` = `te` / `ta`
- API: `POST /release_task`, `POST /query_result`, `GET /v1/audio` (Bearer key)
- Public link: Cloudflare quick tunnel (free, account అవసరం లేదు)
- Own voice: [Applio](https://github.com/IAHispano/Applio) RVC training + inference, vocals split with [audio-separator](https://github.com/nomadkaraoke/python-audio-separator)
- `raagam_gateway.py`: our own FastAPI server in front of ACE-Step that adds `/voice/*`
