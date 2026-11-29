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
5. Cell 3 చివర **▶ Raagam app lo connect cheyyi** బటన్ వస్తుంది. దాన్ని నొక్కితే app ఓపెన్ అయి ఆటోమేటిక్‌గా కనెక్ట్ అవుతుంది. ఏ key అవసరం లేదు.
6. బటన్ పని చేయకపోతే పైన వచ్చే `https://xxxx.trycloudflare.com` link కాపీ చేసి app లో **సర్వర్ → Server link** దగ్గర పెట్టి **కనెక్ట్ చేయి** నొక్కండి.

## నా గొంతు (మీ సొంత గొంతుతో పాటలు)

1. సర్వర్ ఆన్ చేసి app కనెక్ట్ చేయండి.
2. App లో **వాయిస్ లైబ్రరీ → + నా గొంతు జోడించు** నొక్కండి. పేరు రాసి, ఆడ/మగ ఎంచుకుని, "ఇది నా సొంత గొంతు" టిక్ చేయండి.
3. **MP3 అప్‌లోడ్** నొక్కి మీ గొంతు రికార్డింగ్స్ ఎంచుకోండి. మొత్తం 5–10 నిమిషాలు ఉండాలి. పాడినవి బెస్ట్, మాట్లాడినవి కూడా పనిచేస్తాయి. Background music ఉన్నా సర్వర్ గొంతు వేరు చేస్తుంది, కానీ శబ్దం లేనివి ఇంకా బాగుంటాయి.
4. **గొంతు నేర్చుకో** నొక్కండి. Training కి 30–90 నిమిషాలు పట్టవచ్చు, ఆ సమయంలో Kaggle ఆన్‌లో ఉంచండి.
5. "సిద్ధం ✓" వచ్చాక app ఆ గొంతుని మీ ఫోన్‌లో సేవ్ చేస్తుంది ("ఫోన్‌లో సేవ్ ✓"). ▶ విని, **ఎంచుకో** నొక్కండి. తర్వాత పాటలన్నీ ఆ గొంతులో వస్తాయి.

కొత్త Kaggle session లో app కనెక్ట్ అవ్వగానే ఫోన్‌లో సేవ్ అయిన గొంతులను సర్వర్‌కి మళ్లీ పంపుతుంది. మళ్లీ నేర్చుకోవాల్సిన అవసరం లేదు.

మీ సొంత గొంతు లేదా అనుమతి ఇచ్చిన వాళ్ల గొంతు మాత్రమే వాడండి. సినిమా సింగర్లు, ప్రముఖుల గొంతులు clone చేయకూడదు.

## గుర్తుంచుకోండి

- Kaggle free GPU వారానికి సుమారు 30 గంటలు ఇస్తుంది. పాటలు అయిపోయాక notebook ఆపేయండి.
- ప్రతిసారి సర్వర్ ఆన్ చేసినప్పుడు కొత్త link వస్తుంది. Connect బటన్ మళ్లీ నొక్కండి.
- Cell 3 (Keep alive) రన్ అవుతూ ఉన్నంత సేపే సర్వర్ పని చేస్తుంది.
- ఏదైనా error వస్తే notebook లో వచ్చిన log ని Claude కి పంపండి.

## Tech

- Model: [ACE-Step 1.5](https://github.com/ace-step/ACE-Step-1.5): 50+ భాషల lyrics, `vocal_language` = `te` / `ta`
- API: `POST /release_task`, `POST /query_result`, `GET /v1/audio` (Bearer key)
- Public link: Cloudflare quick tunnel (free, account అవసరం లేదు)
- Own voice: [Applio](https://github.com/IAHispano/Applio) RVC training + inference, vocals split with [audio-separator](https://github.com/nomadkaraoke/python-audio-separator)
- `raagam_gateway.py`: our own FastAPI server in front of ACE-Step that adds `/voice/*`
