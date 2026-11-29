"""
Raagam Gateway: our own server in front of ACE-Step 1.5, plus "Naa Gonthu" (your own voice).

  /release_task, /query_result, /v1/audio  -> passed through to ACE-Step (port 8001)
  POST /voice/upload?name=&ext=            -> body = one audio file of the user's own voice
  POST /voice/train   {"name", "epochs"}   -> separate vocals, train an RVC model (Applio)
  GET  /voice/status?name=                 -> {"state": none|uploaded|running|ready|error, ...}
  POST /voice/sing    {"name","file"}      -> re-sing an ACE-Step song in that voice (job)
  GET  /voice/job?id=  /voice/file?id=     -> job state, finished MP3
  GET  /voice/list                         -> every voice on this server and its state
  GET  /voice/export?name=                 -> zip of a trained voice (the app keeps it as a backup)
  POST /voice/import?name=                 -> body = that zip; restores the voice on a fresh server
  POST /voice/delete?name=                 -> removes a voice from this server
  POST /upload?ext=                        -> body = an audio file from the phone; returns its server path
                                              (used for Extend / Cover / Replace section on any song)
  POST /stems  {"path"}                    -> split a song into vocals + music (job)
  GET  /job?id=  /job/file?id=&k=          -> stems job state and files
  POST /lyrics {"prompt","lang"}           -> AI lyrics from a short idea (ACE-Step LM)

Run: RAAGAM_KEY=... uvicorn raagam_gateway:app --host 127.0.0.1 --port 8000
"""
import glob
import json
import os
import re
import subprocess
import threading
import time
import urllib.parse
import uuid
import zipfile

import httpx
from fastapi import FastAPI, HTTPException, Request
from fastapi.responses import FileResponse, JSONResponse, Response

KEY = os.environ.get("RAAGAM_KEY", "")
ACE = "http://127.0.0.1:8001"
W = os.environ.get("RAAGAM_WORK", "/kaggle/working")
APPLIO = f"{W}/applio"
PY = f"{APPLIO}/.venv/bin/python"
SEP = f"{APPLIO}/.venv/bin/audio-separator"
SEP_MODEL = "UVR-MDX-NET-Inst_HQ_3.onnx"
VOICES = f"{W}/voices"
JOBS = f"{W}/jobs"
LOG = f"{W}/voice.log"

os.makedirs(VOICES, exist_ok=True)
os.makedirs(JOBS, exist_ok=True)

app = FastAPI(title="Raagam Gateway")
gpu = threading.Lock()          # one heavy GPU task at a time
train_state = {}                # name -> dict
jobs = {}                       # id -> dict


# ---------------- helpers ----------------

def auth(req: Request):
    if KEY and req.headers.get("authorization", "") != "Bearer " + KEY:
        raise HTTPException(401, "bad key")


def safe(name: str) -> str:
    n = re.sub(r"[^a-zA-Z0-9_-]", "", (name or "").strip().replace(" ", "-"))[:40]
    if not n:
        raise HTTPException(400, "bad voice name")
    return n


def run(cmd, cwd=None, timeout=None):
    with open(LOG, "a") as lg:
        lg.write("\n$ " + " ".join(cmd) + "\n")
        lg.flush()
        r = subprocess.run(cmd, cwd=cwd, stdout=lg, stderr=subprocess.STDOUT, timeout=timeout)
    if r.returncode != 0:
        raise RuntimeError(f"{cmd[1] if len(cmd) > 1 else cmd[0]} failed (see voice.log)")


def log_tail(n=600):
    try:
        return open(LOG).read()[-n:]
    except Exception:
        return ""


def separate(src, out_dir, stem=None):
    """Split a song into vocals / instrumental with an open-source UVR model."""
    os.makedirs(out_dir, exist_ok=True)
    cmd = [SEP, src, "--model_filename", SEP_MODEL, "--output_dir", out_dir, "--output_format", "WAV"]
    if stem:
        cmd += ["--single_stem", stem]
    before = set(os.listdir(out_dir))
    run(cmd)
    return [os.path.join(out_dir, f) for f in os.listdir(out_dir) if f not in before]


def find_model(name):
    d = f"{APPLIO}/logs/{name}"
    pths = [p for p in glob.glob(f"{d}/{name}*.pth") if not os.path.basename(p).startswith(("G_", "D_"))]
    idx = glob.glob(f"{d}/*.index")
    if not pths or not idx:
        return None, None
    pths.sort(key=os.path.getmtime)
    idx.sort(key=lambda p: ("added" not in os.path.basename(p), -os.path.getmtime(p)))
    return pths[-1], idx[0]


def raw_files(name):
    d = f"{VOICES}/{name}/raw"
    return sorted(glob.glob(f"{d}/*")) if os.path.isdir(d) else []


# ---------------- ACE-Step pass-through ----------------

async def _forward(req: Request, method: str, path: str):
    auth(req)
    headers = {"Authorization": "Bearer " + KEY} if KEY else {}
    async with httpx.AsyncClient(timeout=900) as c:
        if method == "POST":
            headers["Content-Type"] = req.headers.get("content-type", "application/json")
            r = await c.post(ACE + path, content=await req.body(), headers=headers)
        else:
            r = await c.get(ACE + path, params=dict(req.query_params), headers=headers)
    return Response(r.content, r.status_code, media_type=r.headers.get("content-type"))


@app.get("/health")
async def health():
    try:
        async with httpx.AsyncClient(timeout=5) as c:
            ok = (await c.get(ACE + "/health")).status_code == 200
    except Exception:
        ok = False
    return {"ok": True, "ace": ok, "voices": os.path.exists(PY)}


@app.post("/release_task")
async def release_task(req: Request):
    return await _forward(req, "POST", "/release_task")


@app.post("/query_result")
async def query_result(req: Request):
    return await _forward(req, "POST", "/query_result")


@app.get("/v1/audio")
async def audio(req: Request):
    return await _forward(req, "GET", "/v1/audio")


# ---------------- Naa Gonthu: upload + train ----------------

@app.post("/voice/upload")
async def voice_upload(req: Request, name: str, ext: str = "mp3"):
    auth(req)
    name = safe(name)
    ext = re.sub(r"[^a-z0-9]", "", ext.lower())[:5] or "mp3"
    data = await req.body()
    if len(data) < 20000:
        raise HTTPException(400, "file too small")
    d = f"{VOICES}/{name}/raw"
    os.makedirs(d, exist_ok=True)
    with open(f"{d}/{uuid.uuid4().hex[:8]}.{ext}", "wb") as f:
        f.write(data)
    return {"ok": True, "files": len(raw_files(name))}


def _train(name, epochs):
    st = train_state[name]
    try:
        with gpu:
            st.update(step="separate")
            clean = f"{VOICES}/{name}/clean"
            for f in raw_files(name):
                separate(f, clean, stem="Vocals")
            if not glob.glob(f"{clean}/*.wav"):
                raise RuntimeError("no vocals found in uploads")
            st.update(step="preprocess")
            run([PY, "core.py", "preprocess", "--model-name", name, "--dataset-path", clean,
                 "--sample-rate", "40000", "--cpu-cores", "4"], cwd=APPLIO)
            st.update(step="extract")
            run([PY, "core.py", "extract", "--model-name", name, "--f0-method", "rmvpe",
                 "--cpu-cores", "4", "--gpu", "0", "--sample-rate", "40000"], cwd=APPLIO)
            st.update(step="train")
            run([PY, "core.py", "train", "--model-name", name, "--save-every-epoch", "25",
                 "--sample-rate", "40000", "--total-epoch", str(epochs), "--batch-size", "8",
                 "--gpu", "0", "--save-only-latest"], cwd=APPLIO)
            # training may finish in a child process: wait for the weights file
            for _ in range(720):
                if glob.glob(f"{APPLIO}/logs/{name}/{name}*.pth"):
                    break
                time.sleep(10)
            st.update(step="index")
            run([PY, "core.py", "index", "--model-name", name], cwd=APPLIO)
        if not find_model(name)[0]:
            raise RuntimeError("model file not found after training")
        st.update(state="ready", step="done", finished=time.time())
    except Exception as e:
        st.update(state="error", error=str(e), log=log_tail())


@app.post("/voice/train")
async def voice_train(req: Request):
    auth(req)
    b = await req.json()
    name = safe(b.get("name"))
    epochs = max(20, min(400, int(b.get("epochs", 150))))
    if not raw_files(name):
        raise HTTPException(400, "upload your voice first")
    if train_state.get(name, {}).get("state") == "running":
        return {"ok": True, "state": "running"}
    train_state[name] = {"state": "running", "step": "queued", "started": time.time(), "epochs": epochs}
    threading.Thread(target=_train, args=(name, epochs), daemon=True).start()
    return {"ok": True, "state": "running"}


@app.get("/voice/status")
async def voice_status(req: Request, name: str):
    auth(req)
    name = safe(name)
    st = dict(train_state.get(name, {}))
    if st.get("state") in ("running", "error"):
        st["files"] = len(raw_files(name))
        return st
    if find_model(name)[0]:
        return {"state": "ready", "files": len(raw_files(name))}
    n = len(raw_files(name))
    return {"state": "uploaded" if n else "none", "files": n}


def _state(name):
    st = train_state.get(name, {})
    if st.get("state") in ("running", "error"):
        return {"name": name, "state": st["state"], "step": st.get("step", ""), "error": st.get("error", "")}
    if find_model(name)[0]:
        return {"name": name, "state": "ready"}
    return {"name": name, "state": "uploaded" if raw_files(name) else "none"}


@app.get("/voice/list")
async def voice_list(req: Request):
    auth(req)
    names = set(train_state)
    if os.path.isdir(VOICES):
        names |= set(os.listdir(VOICES))
    if os.path.isdir(f"{APPLIO}/logs"):
        names |= {n for n in os.listdir(f"{APPLIO}/logs") if find_model(n)[0]}
    return {"voices": [_state(n) for n in sorted(names)]}


@app.get("/voice/export")
async def voice_export(req: Request, name: str):
    auth(req)
    name = safe(name)
    pth, idx = find_model(name)
    if not pth:
        raise HTTPException(404, "voice not trained")
    z = f"{JOBS}/{name}-export.zip"
    with zipfile.ZipFile(z, "w", zipfile.ZIP_STORED) as zf:
        zf.write(pth, "model.pth")
        zf.write(idx, "model.index")
    return FileResponse(z, media_type="application/zip", filename=f"{name}.zip")


@app.post("/voice/import")
async def voice_import(req: Request, name: str):
    auth(req)
    name = safe(name)
    data = await req.body()
    tmp = f"{JOBS}/{name}-import.zip"
    with open(tmp, "wb") as f:
        f.write(data)
    d = f"{APPLIO}/logs/{name}"
    os.makedirs(d, exist_ok=True)
    try:
        with zipfile.ZipFile(tmp) as zf:
            with zf.open("model.pth") as src, open(f"{d}/{name}_import.pth", "wb") as dst:
                dst.write(src.read())
            with zf.open("model.index") as src, open(f"{d}/added_{name}_import.index", "wb") as dst:
                dst.write(src.read())
    except Exception:
        raise HTTPException(400, "bad voice backup")
    train_state.pop(name, None)
    return _state(name)


@app.post("/voice/delete")
async def voice_delete(req: Request, name: str):
    auth(req)
    name = safe(name)
    import shutil
    shutil.rmtree(f"{VOICES}/{name}", ignore_errors=True)
    shutil.rmtree(f"{APPLIO}/logs/{name}", ignore_errors=True)
    train_state.pop(name, None)
    return {"ok": True}


# ---------------- Suno-style tools: upload, stems, lyrics ----------------

UPLOADS = f"{JOBS}/uploads"
os.makedirs(UPLOADS, exist_ok=True)


@app.post("/upload")
async def upload(req: Request, ext: str = "mp3"):
    auth(req)
    ext = re.sub(r"[^a-z0-9]", "", ext.lower())[:5] or "mp3"
    data = await req.body()
    if len(data) < 5000:
        raise HTTPException(400, "file too small")
    path = f"{UPLOADS}/{uuid.uuid4().hex[:12]}.{ext}"
    with open(path, "wb") as f:
        f.write(data)
    return {"path": path}


def _stems(jid, path):
    j = jobs[jid]
    try:
        with gpu:
            outs = separate(path, f"{JOBS}/{jid}")
        files = {}
        for f in outs:
            k = "vocals" if "(Vocals)" in f else "instrumental" if "(Instrumental)" in f else None
            if k:
                mp3 = f[:-4] + ".mp3"
                run(["ffmpeg", "-y", "-loglevel", "error", "-i", f, "-b:a", "192k", mp3])
                files[k] = mp3
        if len(files) < 2:
            raise RuntimeError("could not split the song")
        j.update(state="done", files=files)
    except Exception as e:
        j.update(state="error", error=str(e), log=log_tail())


@app.post("/stems")
async def stems(req: Request):
    auth(req)
    b = await req.json()
    path = str(b.get("path", ""))
    if not path.startswith(UPLOADS) or not os.path.exists(path):
        raise HTTPException(400, "upload the song first")
    jid = uuid.uuid4().hex[:12]
    jobs[jid] = {"state": "running"}
    threading.Thread(target=_stems, args=(jid, path), daemon=True).start()
    return {"id": jid}


@app.get("/job")
async def job(req: Request, id: str):
    auth(req)
    j = jobs.get(id)
    if not j:
        raise HTTPException(404, "no such job")
    out = {k: v for k, v in j.items() if k not in ("files", "path")}
    if j.get("state") == "done" and "files" in j:
        out["files"] = {k: f"/job/file?id={id}&k={k}" for k in j["files"]}
    return out


@app.get("/job/file")
async def job_file(req: Request, id: str, k: str):
    auth(req)
    j = jobs.get(id)
    if not j or k not in j.get("files", {}):
        raise HTTPException(404, "not ready")
    return FileResponse(j["files"][k], media_type="audio/mpeg")


@app.post("/lyrics")
async def lyrics(req: Request):
    auth(req)
    b = await req.json()
    lang = "ta" if b.get("lang") == "ta" else "te"
    name = "Tamil" if lang == "ta" else "Telugu"
    prompt = f"{str(b.get('prompt', ''))[:400]}. Write original song lyrics in {name} script only."
    body = {"prompt": prompt, "lyrics": "", "temperature": 0.9,
            "param_obj": json.dumps({"language": lang, "vocal_language": lang})}
    headers = {"Authorization": "Bearer " + KEY} if KEY else {}
    try:
        async with httpx.AsyncClient(timeout=300) as c:
            r = await c.post(ACE + "/format_input", json=body, headers=headers)
    except httpx.HTTPError:
        raise HTTPException(503, "song engine not ready")
    if r.status_code != 200:
        raise HTTPException(r.status_code, "lyrics failed")
    d = r.json().get("data") or {}
    text = (d.get("lyrics") or "").strip()
    if not text:
        raise HTTPException(500, "no lyrics returned")
    return {"lyrics": text, "caption": d.get("caption", "")}


# ---------------- Naa Gonthu: sing a song in that voice ----------------

def _local_ace_path(file):
    q = urllib.parse.urlparse(file).query
    p = urllib.parse.parse_qs(q).get("path", [None])[0]
    return p if p and os.path.exists(p) else None


def _sing(jid, name, file, pitch):
    j = jobs[jid]
    try:
        pth, idx = find_model(name)
        if not pth:
            raise RuntimeError("voice not trained")
        d = f"{JOBS}/{jid}"
        os.makedirs(d, exist_ok=True)
        src = _local_ace_path(file)
        if not src:
            src = f"{d}/song.mp3"
            url = file if file.startswith("http") else ACE + file
            r = httpx.get(url, headers={"Authorization": "Bearer " + KEY} if KEY else {}, timeout=300)
            r.raise_for_status()
            open(src, "wb").write(r.content)
        with gpu:
            j.update(step="separate")
            outs = separate(src, f"{d}/stems")
            voc = next((f for f in outs if "(Vocals)" in f), None)
            inst = next((f for f in outs if "(Instrumental)" in f), None)
            if not voc or not inst:
                raise RuntimeError("could not split the song")
            j.update(step="convert")
            conv = f"{d}/naa_gonthu.wav"
            run([PY, "core.py", "infer", "--input-path", voc, "--output-path", conv,
                 "--pth-path", pth, "--index-path", idx, "--pitch", str(pitch),
                 "--f0-method", "rmvpe", "--index-rate", "0.6", "--protect", "0.33",
                 "--export-format", "WAV"], cwd=APPLIO)
            if not os.path.exists(conv):
                raise RuntimeError("voice conversion produced no file")
        j.update(step="mix")
        out = f"{d}/final.mp3"
        run(["ffmpeg", "-y", "-loglevel", "error", "-i", inst, "-i", conv, "-filter_complex",
             "[1:a]volume=1.15[v];[0:a][v]amix=inputs=2:duration=longest:normalize=0,alimiter=limit=0.95",
             "-b:a", "192k", out])
        j.update(state="done", step="done", path=out)
    except Exception as e:
        j.update(state="error", error=str(e), log=log_tail())


@app.post("/voice/sing")
async def voice_sing(req: Request):
    auth(req)
    b = await req.json()
    name = safe(b.get("name"))
    file = str(b.get("file", ""))
    if not file:
        raise HTTPException(400, "file missing")
    pitch = max(-24, min(24, int(b.get("pitch", 0))))
    jid = uuid.uuid4().hex[:12]
    jobs[jid] = {"state": "running", "step": "queued"}
    threading.Thread(target=_sing, args=(jid, name, file, pitch), daemon=True).start()
    return {"ok": True, "id": jid}


@app.get("/voice/job")
async def voice_job(req: Request, id: str):
    auth(req)
    j = jobs.get(id)
    if not j:
        raise HTTPException(404, "no such job")
    out = {k: v for k, v in j.items() if k != "path"}
    if j.get("state") == "done":
        out["file"] = f"/voice/file?id={id}"
    return JSONResponse(out)


@app.get("/voice/file")
async def voice_file(req: Request, id: str):
    auth(req)
    j = jobs.get(id)
    if not j or j.get("state") != "done":
        raise HTTPException(404, "not ready")
    return FileResponse(j["path"], media_type="audio/mpeg", filename="raagam.mp3")
