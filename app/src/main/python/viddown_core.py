"""viddown_core - APK icindeki indirme cekirdegi. Girdi/cikti JSON string."""
import json
import hashlib
import os
import re
import struct
import subprocess
import tempfile
import sys
import threading
import time
import urllib.parse
import urllib.request
import http.client
from concurrent.futures import ThreadPoolExecutor

UA = ("Mozilla/5.0 (Linux; Android 14; Pixel 7) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36")
# 6.42: ayni akistan es zamanli indirilen parca sayisi (kullanici ayari yok; sabit)
_PARCA_ISCI = 8
ATLA = {"host", "content-length", "accept-encoding", "connection"}
ATTR = re.compile(r'([A-Za-z0-9\-]+)=("[^"]*"|[^,]*)')
DIL = {"tr": "Turkce", "en": "Ingilizce", "de": "Almanca", "fr": "Fransizca",
       "ar": "Arapca", "es": "Ispanyolca", "ru": "Rusca", "it": "Italyanca"}

# ---------------------------------------------------------------- iptal / devam
# Kotlin tarafi "Duraklat" veya "Iptal" dediginde bu bayrak kalkar. Indirme
# dongusu bayragi gorunce durur; yarim kalan segmentler DISKTE KALIR ve ayni
# ise "Devam" dendiginde tekrar indirilmez (gercek duraklat/devam).
_IPTAL = threading.Event()
_IPTAL_NEDEN = [""]

# 6.16: TEK isi durdurma. Kart uzerindeki "Durdur" dugmesi URL'yi verir; o
# sirada baska indirmeler devam eder. _IPTAL (yukarida) ise TUM isler icin
# bildirimdeki "Duraklat" / "Iptal" tarafindan kullanilir.
_IPTAL_URL = {}
_IPTAL_URL_K = threading.Lock()


def iptal(neden="iptal", url=""):
    """Kotlin tarafindan cagrilir (baska thread'den guvenli).

    url verilirse SADECE o is durur, geri kalanlar calismaya devam eder.
    url bos ise tum indirmeler durur (global duraklat/iptal).
    """
    if url:
        with _IPTAL_URL_K:
            _IPTAL_URL[url] = neden
        return
    _IPTAL_NEDEN[0] = neden
    _IPTAL.set()


def iptal_temizle():
    _IPTAL_NEDEN[0] = ""
    _IPTAL.clear()


def iptal_url_temizle(url):
    """Bir is yeniden baslarken o ise ait durdurma isaretini kaldirir."""
    if not url:
        return
    with _IPTAL_URL_K:
        _IPTAL_URL.pop(url, None)


def _iptal_mi(kapsam=""):
    if kapsam:
        with _IPTAL_URL_K:
            if _IPTAL_URL.get(kapsam):
                return True
    return _IPTAL.is_set()


def _iptal_kontrol(kapsam=""):
    if kapsam:
        with _IPTAL_URL_K:
            neden = _IPTAL_URL.get(kapsam)
        if neden:
            raise RuntimeError("IPTAL:" + (neden or "iptal"))
    if _IPTAL.is_set():
        raise RuntimeError("IPTAL:" + (_IPTAL_NEDEN[0] or "iptal"))


# ---------------------------------------------------------------- yt-dlp yolu
_YT_DIZIN = ""
_YT_KILIT = threading.RLock()        # paralel indirmelerde sys.modules yarisi
_YT_HAZIR = [False]


def _yt_kur():
    """Kilit TUTULURKEN cagrilir: yolu sys.path'e ekler, eski modulleri birakir."""
    if _YT_DIZIN and os.path.isdir(_YT_DIZIN):
        if _YT_DIZIN not in sys.path:
            sys.path.insert(0, _YT_DIZIN)
        for ad in list(sys.modules):
            if ad == "yt_dlp" or ad.startswith("yt_dlp."):
                try:
                    del sys.modules[ad]
                except Exception:
                    pass
        try:
            import importlib
            importlib.invalidate_caches()
        except Exception:
            pass
    _YT_HAZIR[0] = True


def yt_dizin(yol="", zorla=False):
    """Uygulama icinden guncellenen yt-dlp klasorunu kaydeder.
    APK guncellemesi olmadan yeni yt-dlp kullanilir.

    NOT: paralel indirmelerde iki is ayni anda buraya girerse biri digerinin
    yt_dlp modullerini siliyordu. Artik kilitli ve yalnizca gerektiginde
    (yol degisti ya da zorla=True) calisir."""
    global _YT_DIZIN
    with _YT_KILIT:
        if yol:
            if _YT_DIZIN != yol:
                zorla = True
            _YT_DIZIN = yol
        if _YT_HAZIR[0] and not zorla:
            return _YT_DIZIN
        _yt_kur()
        return _YT_DIZIN


def _yt():
    """yt_dlp modulunu (guncellenmis surum varsa onu) dondurur."""
    with _YT_KILIT:
        if not _YT_HAZIR[0]:
            _yt_kur()
        import yt_dlp
        return yt_dlp


def _j(x):
    return json.dumps(x, ensure_ascii=False)


def _hdr(hj):
    h = {"User-Agent": UA, "Accept": "*/*"}
    try:
        d = json.loads(hj or "{}")
    except Exception:
        d = {}
    for k, v in (d or {}).items():
        if isinstance(k, str) and isinstance(v, str) and k.lower() not in ATLA:
            h[k] = v
    return h


def _get(url, h, limit=8000000, timeout=60):
    req = urllib.request.Request(url, headers=h)
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return r.read(limit), r.geturl()


# ---------------------------------------------------------------- 6.41: keep-alive
# Segment indirmede urllib her istekte YENI TCP+TLS baglantisi aciyordu.
# Kisa parcali HLS akislarinda (2-5 sn'lik parca = 0.5-2 MB) baglanti kurma
# suresi aktarim suresine yakin olabiliyor; olculdu: 700 KB'lik parcalar +
# 120 ms el sikisma taklidi ile urllib 18 MB/s iken kalici baglanti 150 MB/s.
# Bu yuzden her is parcacigi kendi baglantisini saklar ve parcalari onun
# uzerinden sirayla indirir.
_KA_YEREL = threading.local()


def _ka_baglar():
    d = getattr(_KA_YEREL, "baglar", None)
    if d is None:
        d = {}
        _KA_YEREL.baglar = d
    return d


def _ka_kapat(anahtar=None):
    d = _ka_baglar()
    try:
        if anahtar is None:
            for b in list(d.values()):
                try:
                    b.close()
                except Exception:
                    pass
            d.clear()
        else:
            b = d.pop(anahtar, None)
            if b is not None:
                try:
                    b.close()
                except Exception:
                    pass
    except Exception:
        pass


def _ka_bag(http_mi, host, port, https, timeout):
    d = _ka_baglar()
    anahtar = (https, host, port)
    b = d.get(anahtar)
    if b is None:
        if https:
            b = http.client.HTTPSConnection(host, port, timeout=timeout)
        else:
            b = http.client.HTTPConnection(host, port, timeout=timeout)
        d[anahtar] = b
    else:
        try:
            b.timeout = timeout
            if b.sock is not None:
                b.sock.settimeout(timeout)
        except Exception:
            pass
    return anahtar, b


def _ka_get(url, h, limit=128 * 1048576, timeout=90, yonlendir=5):
    """6.41: kalıcı (keep-alive) baglantiyla GET.

    Donus: (veri, son_url). Hata durumunda `_get` ile ayni sekilde
    urllib.error.HTTPError / OSError siniflari firla (tekrar/iptal mantigi
    `_ag_hatasi` ile ayrisiyor).
    """
    son = url
    for _ in range(yonlendir + 1):
        u = urllib.parse.urlsplit(son)
        https = (u.scheme == "https")
        host = u.hostname or ""
        port = u.port or (443 if https else 80)
        yol = (u.path or "/")
        if u.query:
            yol += "?" + u.query
        hh = {}
        for k, v in (h or {}).items():
            if k.lower() in ("connection", "accept-encoding"):
                continue
            hh[k] = v
        hh["Connection"] = "keep-alive"
        hh.setdefault("Accept-Encoding", "identity")
        anahtar, b = _ka_bag(False, host, port, https, timeout)
        try:
            b.request("GET", yol, headers=hh)
            r = b.getresponse()
        except Exception:
            # bu baglanti bayatlamis olabilir -> bir kez tazele
            _ka_kapat(anahtar)
            anahtar, b = _ka_bag(False, host, port, https, timeout)
            b.request("GET", yol, headers=hh)
            r = b.getresponse()
        if r.status in (301, 302, 303, 307, 308):
            yer = r.getheader("Location")
            try:
                r.read(65536)
            except Exception:
                pass
            if r.will_close:
                _ka_kapat(anahtar)
            if not yer:
                raise urllib.error.HTTPError(son, r.status, r.reason, r.msg, None)
            son = urllib.parse.urljoin(son, yer)
            continue
        if r.status >= 400:
            try:
                r.read(65536)
            except Exception:
                pass
            if r.will_close:
                _ka_kapat(anahtar)
            raise urllib.error.HTTPError(son, r.status, r.reason, r.msg, None)
        veri = r.read(limit)
        if r.will_close or (r.getheader("Content-Length") and
                            len(veri) >= int(r.getheader("Content-Length") or 0)):
            # sunucu kapatmayi istediyse ya da govde bittiyse baglanti
            # yine kullanilabilir olabilir; will_close ise birak.
            if r.will_close:
                _ka_kapat(anahtar)
        return veri, son
    raise RuntimeError("cok fazla yonlendirme")


def _ka_dosya(url, h, yol, ilerleme=None, timeout=90, yonlendir=5,
              parca=262144):
    """6.42: keep-alive baglantiyla indirip DOGRUDAN dosyaya yazar.

    `ilerleme(n)` her parca yazildikca cagrilir (n = o parcanin bayti);
    hata olursa yazilan kisim icin `ilerleme(-yazilan)` cagrilir ki
    disaridaki sayac sismesin. Donus: toplam bayt.
    """
    son = url
    for _ in range(yonlendir + 1):
        u = urllib.parse.urlsplit(son)
        https = (u.scheme == "https")
        host = u.hostname or ""
        port = u.port or (443 if https else 80)
        p = (u.path or "/")
        if u.query:
            p += "?" + u.query
        hh = {}
        for k, v in (h or {}).items():
            if k.lower() in ("connection", "accept-encoding"):
                continue
            hh[k] = v
        hh["Connection"] = "keep-alive"
        hh.setdefault("Accept-Encoding", "identity")
        anahtar, b = _ka_bag(False, host, port, https, timeout)
        try:
            b.request("GET", p, headers=hh)
            r = b.getresponse()
        except Exception:
            _ka_kapat(anahtar)
            anahtar, b = _ka_bag(False, host, port, https, timeout)
            b.request("GET", p, headers=hh)
            r = b.getresponse()
        if r.status in (301, 302, 303, 307, 308):
            yer = r.getheader("Location")
            try:
                r.read(65536)
            except Exception:
                pass
            if r.will_close:
                _ka_kapat(anahtar)
            if not yer:
                raise urllib.error.HTTPError(son, r.status, r.reason, r.msg, None)
            son = urllib.parse.urljoin(son, yer)
            continue
        if r.status >= 400:
            try:
                r.read(65536)
            except Exception:
                pass
            if r.will_close:
                _ka_kapat(anahtar)
            raise urllib.error.HTTPError(son, r.status, r.reason, r.msg, None)
        yazilan = 0
        try:
            uzunluk = r.getheader("Content-Length")
            uzunluk = int(uzunluk) if uzunluk else 0
            with open(yol, "wb") as f:
                while True:
                    parc = r.read(parca)
                    if not parc:
                        break
                    f.write(parc)
                    yazilan += len(parc)
                    if ilerleme is not None:
                        try:
                            ilerleme(len(parc))
                        except Exception:
                            pass
            if uzunluk and yazilan < uzunluk:
                raise IOError("eksik indirme: %d/%d" % (yazilan, uzunluk))
            if r.will_close:
                _ka_kapat(anahtar)
            return yazilan
        except Exception:
            if ilerleme is not None and yazilan:
                try:
                    ilerleme(-yazilan)
                except Exception:
                    pass
            if r.will_close:
                _ka_kapat(anahtar)
            raise
    raise RuntimeError("cok fazla yonlendirme")


def _attr(s):
    d = {}
    for m in ATTR.finditer(s):
        k, v = m.group(1).upper(), m.group(2)
        d[k] = v[1:-1] if v.startswith('"') else v.strip()
    return d


def parse_m3u8(text, base):
    d = {"master": False, "variants": [], "audio": [], "duration": 0.0,
         "segments": [], "sureler": [], "drm": False, "live": False,
         "type": None,
         "aes": False, "init": "", "altyazilar": [], "uzanti": ""}
    a = text.lower()
    if "widevine" in a or "playready" in a or "sample-aes" in a:
        d["drm"] = True
    if "method=aes-128" in a.replace(" ", ""):
        d["aes"] = True
    lines = [x.strip() for x in text.splitlines() if x.strip()]
    # 6.21: her parcanin kendi suresi (kesit/baslangic-bitis icin)
    bekleyen_sure = 0.0
    i = 0
    while i < len(lines):
        s = lines[i]
        if s.startswith("#EXT-X-STREAM-INF:"):
            d["master"] = True
            at = _attr(s.split(":", 1)[1])
            uri, j = None, i + 1
            while j < len(lines):
                if not lines[j].startswith("#"):
                    uri = lines[j]
                    break
                j += 1
            if uri:
                res = (at.get("RESOLUTION") or "").lower()
                w = h = 0
                if "x" in res:
                    try:
                        w, h = [int(x) for x in res.split("x")[:2]]
                    except Exception:
                        pass
                d["variants"].append({
                    "url": urllib.parse.urljoin(base, uri), "w": w, "h": h,
                    "bw": int(at.get("AVERAGE-BANDWIDTH")
                              or at.get("BANDWIDTH") or 0),
                    "codecs": at.get("CODECS") or "",
                    "fps": at.get("FRAME-RATE") or "",
                    "audio_group": at.get("AUDIO") or ""})
                i = j
        elif s.startswith("#EXT-X-MEDIA:"):
            at = _attr(s.split(":", 1)[1])
            tip = (at.get("TYPE") or "").upper()
            if tip == "AUDIO" and at.get("URI"):
                d["audio"].append({
                    "group": at.get("GROUP-ID") or "",
                    "lang": (at.get("LANGUAGE") or "und").lower(),
                    "name": at.get("NAME") or "",
                    "default": (at.get("DEFAULT") or "").lower() == "yes",
                    "url": urllib.parse.urljoin(base, at["URI"])})
            elif tip == "SUBTITLES" and at.get("URI"):
                d["altyazilar"].append({
                    "grup": at.get("GROUP-ID") or "",
                    "dil": (at.get("LANGUAGE") or "und").lower(),
                    "ad": at.get("NAME") or "",
                    "varsayilan": (at.get("DEFAULT") or "").lower() == "yes",
                    "url": urllib.parse.urljoin(base, at["URI"])})
        elif s.startswith("#EXT-X-MAP:"):
            # fMP4 / CMAF: parcalardan ONCE init segment yazilmali, yoksa
            # birlestirilen dosya oynatilamaz.
            at = _attr(s.split(":", 1)[1])
            if at.get("URI"):
                d["init"] = urllib.parse.urljoin(
                    base, at["URI"].strip('"'))
        elif s.startswith("#EXTINF:"):
            try:
                bekleyen_sure = float(s.split(":", 1)[1].split(",")[0])
                d["duration"] += bekleyen_sure
            except Exception:
                bekleyen_sure = 0.0
        elif s.startswith("#EXT-X-PLAYLIST-TYPE:"):
            d["type"] = s.split(":", 1)[1].strip().upper()
        elif not s.startswith("#"):
            d["segments"].append(urllib.parse.urljoin(base, s))
            d["sureler"].append(bekleyen_sure)
            bekleyen_sure = 0.0
            if not d["uzanti"]:
                yol = urllib.parse.urlsplit(d["segments"][-1]).path
                e = os.path.splitext(yol)[1].lower()
                if e in (".ts", ".m4s", ".mp4", ".aac", ".m4a", ".vtt"):
                    d["uzanti"] = e
        i += 1
    if not d["master"] and d["type"] != "VOD":
        d["live"] = "#EXT-X-ENDLIST" not in text.upper()
    # altyazi listesi mi? (sublist*.txt gibi)
    if d["segments"] and all(
            urllib.parse.urlsplit(x).path.lower().endswith((".vtt", ".webvtt"))
            for x in d["segments"]):
        d["tip"] = "ALTYAZI"
    return d


def _mp4_mu(veri):
    """Baytlarda MP4/ftyp imzasi var mi?"""
    try:
        bas = veri[:64]
        if b"ftyp" in bas:
            return True
        if bas[:4] in (b"\x00\x00\x00\x18", b"\x00\x00\x00\x20",
                       b"\x00\x00\x00\x1c", b"\x00\x00\x00\x14"):
            return True
        if b"moov" in veri[:4096] or b"mdat" in veri[:4096]:
            return True
    except Exception:
        pass
    return False


def _hls_govde(text, final, h, istenen_url=""):
    """m3u8 metninden secenek listesi uretir. Ag erisimi YAPMAZ
    (ilk segment boyutu disinda, o da denenir ve basarisiz olursa atlanir)."""
    d = parse_m3u8(text, final)
    if d["master"] and d["variants"] and not d["duration"]:
        try:
            r2, f2 = _get(d["variants"][0]["url"], h, limit=2000000)
            d["duration"] = parse_m3u8(
                r2.decode("utf-8", "ignore"), f2)["duration"]
        except Exception:
            pass
    sure = d["duration"]
    gruplar = {}
    for x in d["audio"]:
        gruplar.setdefault(x["group"], []).append(x)

    sec = []
    if d["master"]:
        for v in d["variants"]:
            bw = v["bw"]
            vmb = bw / 8.0 * sure / 1048576.0 if bw and sure else 0.0
            g = gruplar.get(v["audio_group"], [])
            if g:
                tur, dil = "ayri", ", ".join(sorted({x["lang"] for x in g}))
                amb = 128000 / 8.0 * sure / 1048576.0 if sure else 0.0
            elif re.search(r"mp4a|ac-3|ec-3|opus|vorbis", v["codecs"], re.I):
                tur, dil, amb = "gomulu", "gomulu", 0.0
            else:
                tur, dil, amb = "yok", "-", 0.0
            sec.append({
                "etiket": ("%dp" % v["h"]) if v["h"] else (
                    "%d kbps" % (bw // 1000) if bw else "varyant"),
                "kalite": v["h"], "kbps": int(bw / 1000) if bw else 0,
                "hiz": ("%.1f Mbps" % (bw / 1000000.0)) if bw >= 1000000
                       else (("%d kbps" % (bw // 1000)) if bw else ""),
                "mb": round(vmb + amb, 1) if (vmb or amb) else None,
                "ses": tur, "ses_dil": dil, "ses_grup": v["audio_group"],
                "fps": v["fps"], "url": v["url"]})
        sec.sort(key=lambda x: (-(x["kalite"] or 0), -(x["kbps"] or 0)))
    else:
        mb = 0.0
        if d["segments"] and sure:
            try:
                req = urllib.request.Request(
                    d["segments"][0], headers=dict(h, Range="bytes=0-0"))
                with urllib.request.urlopen(req, timeout=20) as r:
                    cr = r.headers.get("Content-Range") or ""
                    b = int(cr.rsplit("/", 1)[1]) if "/" in cr else 0
                if b:
                    mb = b * len(d["segments"]) / 1048576.0
            except Exception:
                pass
        sec.append({"etiket": "Tek kalite", "kalite": 0, "kbps": 0, "hiz": "",
                    "mb": round(mb, 1) if mb else None,
                    "ses": "gomulu", "ses_dil": "?", "ses_grup": "",
                    "fps": "", "url": final})

    sg = []
    for g, xs in gruplar.items():
        sg.append({"grup": g, "diller": [
            {"dil": x["lang"], "ad": DIL.get(x["lang"], x["name"] or x["lang"]),
             "varsayilan": x["default"], "url": x["url"]} for x in xs]})

    bas = urllib.parse.urlparse(istenen_url or final).path.rsplit("/", 1)[-1] or "video"
    return {"tur": "hls", "baslik": bas[:80], "sure": sure or None,
            "drm": d["drm"], "live": d["live"],
            "uzanti": d.get("uzanti") or "",
            "altyazilar": d.get("altyazilar") or [],
            "secenekler": sec, "ses_gruplari": sg}




def hls_metin(metin, taban_url, hj="", istenen_url=""):
    """Disaridan (WebView icinden) alinmis m3u8 metnini cozer."""
    try:
        if not metin or "#EXTM3U" not in metin.upper():
            return _j({"hata": "manifest degil (metin #EXTM3U icermiyor)"})
        d = _hls_govde(metin, taban_url, _hdr(hj), istenen_url or taban_url)
        return _j(d)
    except Exception as e:
        return _j({"hata": "%s: %s" % (type(e).__name__, str(e)[:300])})


def _dil_tahmin(metin):
    """VTT metninden dil tahmini (etiketleme icin, kesin degil)."""
    kucuk = (metin or "").lower()
    if any(c in kucuk for c in "ğış"):
        return "tr"
    return ""


def vtt_srt(metin):
    """WebVTT -> SRT cevirici (ffmpeg gerekmez)."""
    t = (metin or "").replace("\ufeff", "").replace("\r\n", "\n")
    t = t.replace("\r", "\n")
    bloklar = re.split(r"\n\s*\n", t)
    cikti = []
    for b in bloklar:
        satirlar = [x for x in b.split("\n") if x.strip() != ""]
        if not satirlar:
            continue
        # baslik/meta bloklarini atla
        if satirlar[0].strip().upper().startswith(
                ("WEBVTT", "NOTE", "STYLE", "REGION", "X-TIMESTAMP")):
            satirlar = [x for x in satirlar[1:]
                        if not x.strip().upper().startswith(
                            ("NOTE", "STYLE", "REGION", "X-TIMESTAMP"))]
        idx = -1
        for i, s in enumerate(satirlar):
            if "-->" in s:
                idx = i
                break
        if idx < 0:
            continue
        zaman = satirlar[idx].split("-->")
        if len(zaman) < 2:
            continue
        bas = zaman[0].strip().split(" ")[0].replace(".", ",")
        son = zaman[1].strip().split(" ")[0].replace(".", ",")
        govde = "\n".join(satirlar[idx + 1:]).strip()
        govde = re.sub(r"<[^>]+>", "", govde)          # <c>, <i gibi etiketler
        govde = govde.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        if not govde:
            continue
        cikti.append("%s --> %s\n%s" % (bas, son, govde))
    if not cikti:
        return ""
    return "\n".join("%d\n%s" % (i + 1, x) for i, x in enumerate(cikti)) + "\n"


def altyazi_hls(url, hj="", outdir="", ad="altyazi", dil=""):
    """HLS/VTT altyazisini indirip .srt olarak kaydeder.

    - URL bir altyazi *listesi* ise (sublist*.txt): parcalari indirilip birlestirilir
    - Tek .vtt dosyasi ise dogrudan cevrilir
    - Cikti: <ad>[.<dil>].srt
    """
    h = _hdr(hj)
    try:
        raw, final = _get(url, h, limit=8000000, timeout=40)
    except Exception as e:
        return _j({"hata": "ulasilamadi: %s" % str(e)[:160]})
    metin = raw.decode("utf-8", "ignore")
    if "#EXTM3U" in metin.upper():
        d = parse_m3u8(metin, final)
        parcalar = []
        for s in d["segments"]:
            try:
                r2, _ = _get(s, h, limit=4000000, timeout=40)
                parcalar.append(r2.decode("utf-8", "ignore"))
            except Exception:
                continue
        if not parcalar:
            return _j({"hata": "altyazi parcalari indirilemedi"})
        vtt = "\n".join(parcalar)
    elif "WEBVTT" in metin[:400].upper() or "-->" in metin:
        vtt = metin
    else:
        return _j({"hata": "bu adres altyazi degil"})
    srt = vtt_srt(vtt)
    if not srt:
        return _j({"hata": "altyazi cevrilemedi (bos)"})
    d2 = (dil or "").strip() or _dil_tahmin(srt)
    os.makedirs(outdir or ".", exist_ok=True)
    ad2 = _temiz(ad or "altyazi")
    yol = os.path.join(outdir or ".", ad2 + (("." + d2) if d2 else "") + ".srt")
    try:
        with open(yol, "w", encoding="utf-8") as f:
            f.write(srt)
    except Exception as e:
        return _j({"hata": "yazilamadi: %s" % e})
    return _j({"dosya": yol, "dil": d2, "boyut": os.path.getsize(yol),
               "satir": srt.count("\n")})


def altyazi_toplu(urls_json, hj="", outdir="", ad="altyazi"):
    """Birden fazla altyazi adresini tek seferde .srt'ye cevirir."""
    try:
        urls = json.loads(urls_json) if isinstance(urls_json, str) else list(urls_json)
    except Exception:
        urls = []
    yollar, hatalar = [], []
    for i, u in enumerate(urls[:12]):
        try:
            r = json.loads(altyazi_hls(u, hj, outdir, "%s-%d" % (ad, i + 1)))
            if r.get("dosya"):
                yollar.append(r["dosya"])
            else:
                hatalar.append(str(r.get("hata"))[:80])
        except Exception as e:
            hatalar.append("%s: %s" % (type(e).__name__, str(e)[:80]))
    return _j({"dosyalar": yollar, "adet": len(yollar), "hatalar": hatalar})


def hls_info(url, hj="", workdir=""):
    h = _hdr(hj)
    try:
        raw, final = _get(url, h, limit=3000000)
    except Exception as e:
        return _j({"hata": "%s: %s" % (type(e).__name__, e)})
    if _mp4_mu(raw):
        return _j({"tur": "dosya", "baslik": final.rsplit("/", 1)[-1][:80],
                   "sure": None, "drm": False, "live": False,
                   "secenekler": [{"etiket": "Tek dosya", "kalite": 0,
                                   "kbps": 0, "hiz": "", "mb": None,
                                   "ses": "gomulu", "ses_dil": "?",
                                   "ses_grup": "", "fps": "",
                                   "url": final}],
                   "ses_gruplari": []})
    text = raw.decode("utf-8", "ignore")
    if "#EXTM3U" not in text.upper():
        return _j({"hata": "manifest degil"})
    try:
        return _j(_hls_govde(text, final, h, url))
    except Exception as e:
        return _j({"hata": "%s: %s" % (type(e).__name__, str(e)[:300])})


def sayfa_tara(url, hj="", workdir=""):
    """Sayfa HTML'ini indirir; m3u8/mpd/mp4 adreslerini ve iframe'leri cikarir.
    Bulunan iframe'ler bir seviye daha taranir."""
    h = _hdr(hj)
    h["Accept"] = "text/html,application/xhtml+xml,*/*"
    bulunan = []
    gorulen = set()

    def tara(u, derinlik):
        if u in gorulen or derinlik < 0:
            return
        gorulen.add(u)
        try:
            raw, final = _get(u, h, limit=4000000, timeout=30)
        except Exception:
            return
        try:
            metin = raw.decode("utf-8", "ignore")
        except Exception:
            return
        for m in re.finditer(
                r"(?i)(https?:)?//[^\s\"'<>\\]{0,200}?"
                r"\.(?:m3u8|mpd|mp4)(?:\?[^\s\"'<>\\]{0,120})?", metin):
            a = m.group(0)
            if a.startswith("//"):
                a = "https:" + a
            elif a.startswith("/"):
                a = urllib.parse.urljoin(final, a)
            if a not in gorulen:
                bulunan.append(a)
        for m in re.finditer(
                r"(?i)<iframe[^>]+src=[\"']([^\"']+)[\"']", metin):
            a = urllib.parse.urljoin(final, m.group(1))
            if a.startswith("http") and a not in gorulen:
                tara(a, derinlik - 1)

    tara(url, 2)
    return _j({"tur": "tara", "adresler": bulunan[:40],
               "taranan": len(gorulen)})


def _temiz(s):
    s = re.sub(r'[\\/:*?"<>|\r\n\t]+', " ", str(s or "")).strip()
    return (re.sub(r"\s+", " ", s)[:120].strip(" .") or "video")


def _ag_hatasi(e):
    """6.30: Bu hata gecici bir AG/DNS hatasi mi? (tekrar denenmeli)

    Ornek: `<urlopen error [Errno 7] No address associated with hostname>`
    (alan adi cozulemedi — Wi-Fi koptu, DNS gec kaldi), baslanti
    sifirlanmasi, zaman asimi, 429, 5xx. HTTP 4xx (403/404/410 ...) kalici
    sayilir; tekrar denemek sadece zaman kaybi olur.
    """
    try:
        import urllib.error
        if isinstance(e, urllib.error.HTTPError):
            k = getattr(e, "code", 0) or 0
            # 408 (zaman asimi) ve 429 (cok istek) gecicidir; diger 4xx kalici
            return k in (408, 429) or k >= 500
    except Exception:
        pass
    s = str(e).lower()
    for k in ("no address associated", "getaddrinfo", "name or service not known",
              "nodename nor servname", "temporary failure in name resolution",
              "errno 7", "errno -2", "errno -3", "errno -5", "errno 101", "errno 110",
              "errno 111", "errno 104", "network is unreachable",
              "connection reset", "remote end closed", "timed out", "timeout",
              "connection refused", "handshake", "ssl", "broken pipe",
              "incompleteread", "badstatusline", "connection aborted",
              "response not ready", "cannot read from timed out object",
              "too many requests", "429", "temporary", "try again",
              "http error 5", " 500", " 502", " 503", " 504"):
        if k in s:
            return True
    return False


def _get_tekrar(url, h, limit=8000000, timeout=60, deneme=4):
    """6.30: DNS/ag hatasinda artan beklemeyle tekrar dener (manifest icin)."""
    for i in range(deneme):
        try:
            return _get(url, h, limit=limit, timeout=timeout)
        except Exception as e:
            if i == deneme - 1 or not _ag_hatasi(e):
                raise
            b = (1.0, 3.0, 7.0)[min(i, 2)]
            t0 = time.time()
            while time.time() - t0 < b:
                time.sleep(0.3)


def _seg(url, h, yol, deneme=5, kapsam="", ilerleme=None):
    """Tek parcayi indirir.

    6.30: DNS / baglanti hatalarinda ARTAN beklemeyle daha cok deneme
    (1.5, 4, 8, 15 sn). Eskiden 3 deneme x 1.2 sn idi; Wi-Fi bir an
    kopunca (`No address associated with hostname`) koca film "Hata"
    olup duruyordu. Kalici hatalarda (HTTP 403/404) hic beklenmez.

    6.42: parca parca yazilir (RAM'de 128 MB tutulmaz) ve `ilerleme(n)`
    ile ara ilerleme bildirilir.
    """
    gecici = yol + ".ind"
    for i in range(deneme):
        try:
            _iptal_kontrol(kapsam)
            try:
                # 6.41: keep-alive (yeni TCP+TLS kurmadan indir)
                n = _ka_dosya(url, h, gecici, ilerleme=ilerleme, timeout=90)
            except urllib.error.HTTPError:
                raise
            except Exception:
                # keep-alive yolunda beklenmedik bir sey olduysa eski yolla dene
                data, _ = _get(url, h, limit=128 * 1048576, timeout=90)
                with open(gecici, "wb") as f:
                    f.write(data)
                n = len(data)
                if ilerleme is not None:
                    try:
                        ilerleme(n)
                    except Exception:
                        pass
            # once gecici isim, sonra tasi: yarim dosya "hazir" sayilmasin
            os.replace(gecici, yol)
            return n
        except Exception as e:
            try:
                if os.path.isfile(gecici):
                    os.remove(gecici)
            except Exception:
                pass
            if i == deneme - 1:
                raise
            if not _ag_hatasi(e):
                raise
            bekle = (1.5, 4.0, 8.0, 15.0)[min(i, 3)]
            # bekleme sirasinda da iptal (Durdur) dinlenir
            t0 = time.time()
            while time.time() - t0 < bekle:
                _iptal_kontrol(kapsam)
                time.sleep(0.35)


def _klasor_dolu(klasor):
    try:
        return any(f for f in os.listdir(klasor))
    except Exception:
        return False


def _sil_bos(klasor):
    """Yarim/tamamlanmis .ind dosyalarini atar; klasor bossa siler."""
    try:
        for f in os.listdir(klasor):
            p = os.path.join(klasor, f)
            if f.endswith(".ind"):
                try:
                    os.remove(p)
                except Exception:
                    pass
        if not os.listdir(klasor):
            os.rmdir(klasor)
    except Exception:
        pass


def gorsel_indir(url, hj="", outdir="", ad="resim"):
    """6.25: Dogrudan fotograf indirir (Instagram/TikTok/Facebook).

    Video degil de resim (jpg/png/webp/avif/gif) adresi verildiginde kullanilir.
    Uzanti Icerik-Tipi basligindan secilir, yoksa adresin sonuna bakilir.
    Basarisiz olursa RuntimeError atar (download() bunu {"hata": ...} yapar).
    """
    h = dict(hj and _hdr(hj) or _hdr(""))
    if "Accept" not in h or h.get("Accept") == "*/*":
        h["Accept"] = "image/avif,image/webp,image/apng,image/*,*/*;q=0.8"
    os.makedirs(outdir or ".", exist_ok=True)
    guvenli = _temiz(ad or "resim") or "resim"
    req = urllib.request.Request(url, headers=h)
    with urllib.request.urlopen(req, timeout=90) as r:
        tip = (r.headers.get("Content-Type") or "").split(";")[0].strip().lower()
        uz = {"image/jpeg": ".jpg", "image/jpg": ".jpg", "image/pjpeg": ".jpg",
              "image/png": ".png", "image/webp": ".webp", "image/gif": ".gif",
              "image/avif": ".avif", "image/heic": ".heic",
              "image/heif": ".heic"}.get(tip)
        if not uz:
            yol = url.split("?")[0].lower()
            for e in (".jpeg", ".jpg", ".png", ".webp", ".gif", ".avif"):
                if yol.endswith(e):
                    uz = ".jpg" if e == ".jpeg" else e
                    break
        if not uz:
            uz = ".jpg"
        cikti = os.path.join(outdir, guvenli + uz)
        n = 0
        with open(cikti, "wb") as f:
            while True:
                b = r.read(262144)
                if not b:
                    break
                f.write(b)
                n += len(b)
    if n <= 0:
        try:
            os.remove(cikti)
        except Exception:
            pass
        raise RuntimeError("Bos yanit (resim indirilemedi): %s" % url[:120])
    return {"dosya": cikti, "boyut_mb": round(n / 1048576.0, 2), "tip": tip}


def _indir_dosya(url, h, cikti, cb, hiz=0):
    """Duz dosyayi HTTP Range ile indirir; yarida kalirsa kaldigi yerden surer."""
    kapsam = getattr(cb, "kapsam", "") or ""
    var = 0
    try:
        if os.path.isfile(cikti):
            var = os.path.getsize(cikti)
    except Exception:
        var = 0
    hh = dict(h)
    if var > 0:
        hh["Range"] = "bytes=%d-" % var
    req = urllib.request.Request(url, headers=hh)
    with urllib.request.urlopen(req, timeout=120) as r:
        kod = r.getcode()
        if var > 0 and kod != 206:
            # sunucu Range'i yok saydi: bastan indir
            var = 0
        toplam = r.headers.get("Content-Length")
        toplam = int(toplam) + var if toplam else 0
        mod = "ab" if var > 0 else "wb"
        t0 = time.time()
        with open(cikti, mod) as f:
            while True:
                _iptal_kontrol(kapsam)
                b = r.read(262144)
                if not b:
                    break
                f.write(b)
                var += len(b)
                gecen = max(0.5, time.time() - t0)
                if toplam:
                    cb.onProgress(round(var * 100.0 / toplam, 1),
                                  var / 1048576.0, toplam / 1048576.0,
                                  round((var / gecen) / 1048576.0, 2),
                                  0, "Indiriliyor")
                if hiz and hiz > 0:
                    gerekli = var / (hiz * 1024.0)
                    fark = gerekli - gecen
                    if fark > 0:
                        time.sleep(min(fark, 5.0))
    cb.onProgress(100.0, var / 1048576.0, var / 1048576.0, 0.0, 0, "Tamam")
    return cikti


def _klasor_bayt(klasor):
    """Klasordeki toplam bayt (devam eden isin ne kadar indirdigini olcmek icin)."""
    t = 0
    try:
        for f in os.listdir(klasor):
            p = os.path.join(klasor, f)
            if os.path.isfile(p):
                t += os.path.getsize(p)
    except Exception:
        pass
    return t


def _sil_klasor(klasor):
    try:
        for f in os.listdir(klasor):
            try:
                os.remove(os.path.join(klasor, f))
            except Exception:
                pass
        os.rmdir(klasor)
    except Exception:
        pass


def _pl_hazir(klasor, ad, imza):
    """6.18: klasorde BIRLESTIRILMIS dosya (v.ts/a.ts/v.m4s) hazir mi?

    Parcalar tek dosyaya cevrildikten sonra `.part` dosyalari siliniyor.
    Birlestirme (MP4'e cevirme) bir sekilde basarisiz olursa tekrar denemede
    parca bulunamayip TUM video SIFIRDAN iniyordu. Artik hazir dosya +
    imzasi duruyorsa dogrudan o dondurulur.
    """
    try:
        iz = os.path.join(klasor, ad + "_hazir.txt")
        if not os.path.isfile(iz):
            return ""
        ic = open(iz, "r").read().strip().split("\t")
        if len(ic) < 3 or ic[0] != imza:
            return ""
        p = os.path.join(klasor, ad + ic[2])
        if os.path.isfile(p) and os.path.getsize(p) > 0 and \
                str(os.path.getsize(p)) == ic[1]:
            return p
    except Exception:
        pass
    return ""


def _pl_hazir_yaz(klasor, ad, imza, hedef):
    try:
        with open(os.path.join(klasor, ad + "_hazir.txt"), "w") as f:
            f.write("%s\t%d\t%s" % (imza, os.path.getsize(hedef),
                                   os.path.splitext(hedef)[1]))
    except Exception:
        pass


# 6.18: su anda hangi isin hangi gecici klasorde indigi. Kotlin bunu
# ilerleme geri cagrisinda okuyup `devam` olarak kaydeder; boylece uygulama
# indirme/birlestirme sirasinda kapatilsa bile is SIFIRDAN baslamaz.
_CALISAN_KLASOR = {}
_CALISAN_K = threading.Lock()


def _klasor_anahtar(url="", bas=0, son=0):
    try:
        b = float(bas or 0)
        s2 = float(son or 0)
    except Exception:
        b = s2 = 0.0
    return "%s|%d|%d" % (url or "", int(round(b)), int(round(s2)))


def son_klasor(url="", bas=0, son=0):
    try:
        with _CALISAN_K:
            return _CALISAN_KLASOR.get(_klasor_anahtar(url, bas, son), "")
    except Exception:
        return ""


def _klasor_hatirla(url, klasor, bas=0, son=0):
    try:
        with _CALISAN_K:
            k = _klasor_anahtar(url, bas, son)
            if klasor:
                _CALISAN_KLASOR[k] = klasor
            else:
                _CALISAN_KLASOR.pop(k, None)
    except Exception:
        pass


def _devam_var_mi(klasor):
    """6.18: bu klasorden devam edilebilir mi?

    Eskiden yalniz `.part` dosyalari sayiliyordu. Parcalar tek dosyaya
    birlestirildikten sonra `.part` kalmadigi icin "devam edilebilir bir sey
    yok" sayilip is sifirdan indiriliyordu. Artik birlestirilmis `.ts/.m4s`
    dosyalari da devam noktasi sayilir.
    """
    try:
        for f in os.listdir(klasor):
            if f.endswith(".part") or f.endswith(".ts") or f.endswith(".m4s"):
                p = os.path.join(klasor, f)
                try:
                    if os.path.isfile(p) and os.path.getsize(p) > 0:
                        return True
                except Exception:
                    pass
    except Exception:
        pass
    return False


def _indir_pl(pl, h, klasor, ad, cb, pay, agirlik, asama, hiz=0,
              kesit=None, bilgi=None, isci=0):
    """Tek bir HLS listesini indirir; parcalari birlestirip .ts/.m4s dondurur.

    6.21: `kesit` = {"bas": sn, "son": sn} verilirse YALNIZ o araligi kapsayan
    parcalar indirilir (film ortasini indirmek / iki parca halinde indirmek
    icin). `bilgi` sozlugune "kayma" (ilk indirilen parcanin film basindan
    uzakligi, saniye) yazilir; boylece kesim noktasi tam olarak kirpilabilir.
    """
    if bilgi is None:
        bilgi = {}
    bilgi["kayma"] = 0.0
    kapsam = getattr(cb, "kapsam", "") or ""
    raw, final = _get_tekrar(pl, h)
    d = parse_m3u8(raw.decode("utf-8", "ignore"), final)
    bw = 0
    if d["master"] and d["variants"]:
        vs = sorted(d["variants"], key=lambda x: -(x["h"] or 0))
        bw = int(vs[0].get("bw") or 0)
        raw, final = _get_tekrar(vs[0]["url"], h)
        d = parse_m3u8(raw.decode("utf-8", "ignore"), final)
    if d["drm"]:
        raise RuntimeError("DRM korumali")
    if d.get("aes"):
        raise RuntimeError("AES-128 sifreli akis: segment yolu desteklemiyor")
    segs = list(d["segments"])
    sureler = list(d.get("sureler") or [])
    if not segs:
        raise RuntimeError("parca bulunamadi")

    # ---- 6.21: baslangic / bitis (kesit) --------------------------------
    kb = float(kesit.get("bas") or 0) if kesit else 0.0
    ks = float(kesit.get("son") or 0) if kesit else 0.0
    kbl = max(0.0, kb)
    aralik = ""
    if kbl > 0 or ks > 0:
        if len(sureler) != len(segs) or not sureler or d.get("live"):
            bilgi["kesit_hata"] = "parca sureleri bilinmiyor"
        else:
            if ks > 0 and ks <= kbl:
                raise RuntimeError("Bitis zamani baslangictan kucuk")
            baslar = []
            t = 0.0
            for sd in sureler:
                baslar.append(t)
                t += sd
            i0 = i1 = None
            for i, sd in enumerate(sureler):
                s0, s1 = baslar[i], baslar[i] + sd
                if s1 <= kbl:
                    continue
                if ks > 0 and s0 >= ks:
                    break
                if i0 is None:
                    i0 = i
                i1 = i
            if i0 is None:
                raise RuntimeError("Aralikta parca yok "
                                   "(video %.0f sn)" % t)
            bilgi["kayma"] = baslar[i0]
            bilgi["kesit"] = True
            bilgi["parca"] = [i0 + 1, i1 + 1, len(segs)]
            segs = segs[i0:i1 + 1]
            sureler = sureler[i0:i1 + 1]
            aralik = "|k%d-%d" % (int(round(kbl)), int(round(ks)))
    os.makedirs(klasor, exist_ok=True)

    # 6.17: imza artik YALNIZ parca sayisi + uzanti. Onceden parca
    # YOLLARI da imzaya giriyordu; CDN imzali (token'li) yollari her
    # istekte degistirince "playlist degisti" sanilip TUM parcalar
    # siliniyor ve "Devam" sifirdan indiriyordu.
    # 6.21: kesit varsa imzaya aralik da girer (baska araligin parcalari
    # karismasin); kesit yoksa eski bicim aynen korunur (devam eden
    # indirmeler bozulmasin).
    def _ek(u):
        return os.path.splitext(urllib.parse.urlsplit(u).path)[1].lower()
    imza = "%d|%s%s" % (len(segs), _ek(segs[0]), aralik)

    # 6.18: parcalar ZATEN tek dosyaya birlestirilmis olabilir (v.ts / a.ts).
    # Birlestirme/MP4 adimi basarisiz olduysa tekrar denemede segmentleri
    # YENIDEN INDIRMEMEK icin hazir dosya dogrudan dondurulur.
    hazir_dosya = _pl_hazir(klasor, ad, imza)
    if hazir_dosya:
        try:
            cb.onProgress(round(pay + agirlik * 100.0, 1),
                          os.path.getsize(hazir_dosya) / 1048576.0, 0.0, 0.0, 0,
                          asama + " (hazir)")
        except Exception:
            pass
        return hazir_dosya

    # Devam eden klasorde FAZLA parca varsa (playlist kismis) karisiklik
    # olusmasin: eski parcalari at, bastan indir.
    # Ayrica playlist DEGISTIYSE (parca sayisi/yollari farkli) eski parcalar
    # baska icerige ait olabilir: onlari kullanmak bozuk video uretir.
    try:
        imza_yol = os.path.join(klasor, ad + "_plan.txt")
        eski = ""
        if os.path.isfile(imza_yol):
            try:
                eski = open(imza_yol, "r").read().strip()
            except Exception:
                eski = ""
        # Eski surumun 16 haneli md5 imzasi: yukseltmeden sonra bir kez
        # parcalari silmesin diye aynen kabul edilir (yeni bicim yazilir).
        eski_md5 = bool(re.fullmatch(r"[0-9a-f]{16}", eski or ""))
        if eski and not eski_md5 and eski != imza:
            for f in os.listdir(klasor):
                if f.endswith(".part") or f.endswith("_init.seg"):
                    try:
                        os.remove(os.path.join(klasor, f))
                    except Exception:
                        pass
        try:
            with open(imza_yol, "w") as f:
                f.write(imza)
        except Exception:
            pass
    except Exception:
        pass

    try:
        for f in os.listdir(klasor):
            if not f.endswith(".part"):
                continue
            m = re.search(r"_(\d+)\.part$", f)
            if m and int(m.group(1)) >= len(segs):
                os.remove(os.path.join(klasor, f))
    except Exception:
        pass

    # fMP4 init segmenti: parcalardan once yazilir
    init_yol = ""
    if d.get("init"):
        init_yol = os.path.join(klasor, ad + "_init.seg")
        if not (os.path.isfile(init_yol) and os.path.getsize(init_yol) > 0):
            try:
                _seg(d["init"], h, init_yol, kapsam=kapsam)
            except Exception:
                init_yol = ""

    toplam, bitti, bayt = len(segs), [0], [0]
    t0 = time.time()
    kilit = threading.Lock()

    # 6.42: SAYAC VE HIZ DUZELTMESI
    # Eskiden yuzde "bitti parca sayisi"ne, MB ise bayta gore hesaplaniyordu;
    # hiz ise BASLANGICTAN BERI ortalama idi (devam ederken diskte hazir
    # olan baytlar da paya giriyordu) -> hiz 11 MB/s gorunurken gercek hiz
    # 1 MB/s olabiliyordu ve telefonun sayaciyla uyusmuyordu.
    # Artik: toplam bayt tahmini (master AVERAGE-BANDWIDTH x sure), yuzde
    # bayta gore; hiz ise son ~1,5 sn'lik pencerenin ortalamasi; kalan sure
    # (eta) da hesaplanir.
    tahmin = 0
    if bw and sureler and len(sureler) == len(segs):
        try:
            tahmin = int(bw / 8.0 * sum(sureler))
        except Exception:
            tahmin = 0
    pencere = {"t": time.time(), "b": bayt[0], "h": 0.0, "rapor": 0.0}
    rapor_k = threading.RLock()

    def _rapor(zorla=False):
        rapor_k.acquire()
        try:
            simdi = time.time()
            if not zorla and simdi - pencere["rapor"] < 0.30:
                return
            pencere["rapor"] = simdi
            gecen = simdi - pencere["t"]
            hiz_mb = pencere["h"]
            if gecen >= 0.8:
                fark = bayt[0] - pencere["b"]
                if fark > 0:
                    hiz_mb = fark / gecen / 1048576.0
                pencere["h"] = hiz_mb
                pencere["b"] = bayt[0]
                pencere["t"] = simdi
            if tahmin > 0:
                pct = pay + (bayt[0] * 100.0 / tahmin) * agirlik
                # agirlik bir KESIR (1.0 = %100) -> ust sinir pay + 100*agirlik
                if pct > pay + 100.0 * agirlik:
                    pct = pay + 100.0 * agirlik
            else:
                pct = pay + (bitti[0] * 100.0 / toplam) * agirlik
            kalan = 0
            if tahmin > 0 and hiz_mb > 0.02:
                kalan = int(max(0.0, (tahmin - bayt[0]) / 1048576.0 / hiz_mb))
            cb.onProgress(
                round(pct, 1), bayt[0] / 1048576.0,
                tahmin / 1048576.0 if tahmin > 0 else 0.0,
                round(hiz_mb, 2), kalan, asama)
        except Exception:
            pass
        finally:
            rapor_k.release()

    def ilerle(delta):
        # bayt sayaci: _ka_dosya parca parca bildirir; hata olursa negatif
        # degerle duzeltir (sisen sayac olmasin)
        with kilit:
            bayt[0] += delta
        _rapor()

    def isle(pair):
        i, s = pair
        yol = os.path.join(klasor, "%s_%05d.part" % (ad, i))
        n = _seg(s, h, yol, kapsam=kapsam, ilerleme=ilerle)
        with kilit:
            bitti[0] += 1
        _rapor(True)
        # hiz siniri: ortalama hizi asmamak icin gerektigi kadar bekle
        if hiz and hiz > 0:
            with kilit:
                gerekli = (bayt[0] / (hiz * 1024.0))
                fark = gerekli - (time.time() - t0)
            # 6.41: tek uzun uyku yerine 0,5 sn'lik dilimler -> Durdur hemen
            # etki eder
            while fark > 0:
                parca = min(fark, 0.5)
                time.sleep(parca)
                fark -= parca
                _iptal_kontrol(kapsam)

    # Daha once indirilmis segmentler (devam eden is): tekrar indirme
    hazir = 0
    for i in range(toplam):
        p0 = os.path.join(klasor, "%s_%05d.part" % (ad, i))
        try:
            if os.path.isfile(p0) and os.path.getsize(p0) > 0:
                bayt[0] += os.path.getsize(p0)
                hazir += 1
        except Exception:
            pass
    if hazir:
        bitti[0] = hazir
        # hiz penceresi hazir baytlardan BASLASIN (sayac sismesin)
        pencere["t"] = time.time()
        pencere["b"] = bayt[0]
        pencere["h"] = 0.0
        _rapor(True)

    def isle2(pair):
        _iptal_kontrol(kapsam)
        i, sg = pair
        p0 = os.path.join(klasor, "%s_%05d.part" % (ad, i))
        try:
            if os.path.isfile(p0) and os.path.getsize(p0) > 0:
                return
        except Exception:
            pass
        isle(pair)

    # 6.42: kullanici ayari (Ayarlar > Parca es zamanli) ya da varsayilan 8
    try:
        isci = int(isci or 0)
    except Exception:
        isci = 0
    if isci <= 0:
        isci = _PARCA_ISCI
    isci = max(1, min(24, isci))
    isci = min(isci, max(1, toplam))
    with ThreadPoolExecutor(max_workers=isci) as ex:
        for f in [ex.submit(isle2, x) for x in enumerate(segs)]:
            f.result()
    _rapor(True)

    hedef = os.path.join(klasor, ad + (".m4s" if init_yol else ".ts"))
    # 6.18: once gecici dosyaya yaz, sonra atomik tasi. Boylece yarida kesilen
    # bir birlestirme "hazir" sanilip bozuk video uretmez.
    gecici_hedef = hedef + ".k"
    with open(gecici_hedef, "wb") as out:
        if init_yol and os.path.isfile(init_yol):
            with open(init_yol, "rb") as f:
                while True:
                    b = f.read(1048576)
                    if not b:
                        break
                    out.write(b)
        for i in range(toplam):
            p = os.path.join(klasor, "%s_%05d.part" % (ad, i))
            with open(p, "rb") as f:
                while True:
                    b = f.read(1048576)
                    if not b:
                        break
                    out.write(b)
            try:
                os.remove(p)
            except Exception:
                pass
    os.replace(gecici_hedef, hedef)
    _pl_hazir_yaz(klasor, ad, imza, hedef)
    return hedef


_CEREZ = ""


def ayar(cerez=""):
    """Uygulama tarafindan cagrilir: cerez dosyasinin yolunu kaydeder."""
    global _CEREZ
    _CEREZ = cerez or ""
    var = bool(_CEREZ and os.path.isfile(_CEREZ) and os.path.getsize(_CEREZ) > 0)
    return _j({"cerez": var})


def _cerez_yolu(outdir):
    for p in (_CEREZ, os.path.join(outdir, "cookies.txt")):
        try:
            if p and os.path.isfile(p) and os.path.getsize(p) > 0:
                return p
        except Exception:
            pass
    return None


def _ydl_opts(outdir, hj, probe=False, cb=None, ffmpeg_bin="", yukseklik=0,
              mod="mp4", hiz=0, kesit=None, liste=False, altyazi=False,
              alt_dil="", alt_oto=0):
    # DIKKAT: sadece dosya var mi diye bakmak yetmez. Android'de dosya durup
    # CALISTIRILAMIYORSA yt-dlp birlesme istegini reddeder ("ffmpeg is not
    # installed"). Bu yuzden gercek test: -version calisiyor mu?
    ff = _ff_calisir(ffmpeg_bin)
    o = {"quiet": True, "no_warnings": True, "noplaylist": not liste,
         "nocheckcertificate": True, "socket_timeout": 30, "retries": 3,
         "fragment_retries": 3, "concurrent_fragment_downloads": 4,
         "http_headers": _hdr(hj),
         "outtmpl": {"default": os.path.join(outdir, "%(title).120B.%(ext)s")}}
    ck = _cerez_yolu(outdir)
    if ck:
        o["cookiefile"] = ck
    if int(hiz or 0) > 0:
        o["ratelimit"] = int(hiz) * 1024
    dil = (alt_dil or "").strip()
    if altyazi and not probe:
        # Altyaziyi videoya gommenin yaninda AYRI dosya olarak da kaydet.
        # YouTube: elle yazilmis alt yazi (writesubtitles) ya da otomatik
        # (writeautomaticsub) — kullanici hangisini sectiyse o.
        if dil:
            o["writesubtitles"] = not int(alt_oto or 0)
            o["writeautomaticsub"] = bool(int(alt_oto or 0))
            o["subtitleslangs"] = [dil]
        else:
            o["writesubtitles"] = True
            o["writeautomaticsub"] = False
            o["subtitleslangs"] = ["tr", "tur", "en", "eng"]
        # ffmpeg yoksa yt-dlp srt'ye ceviremez; vtt indirilir (oynatici ikisini de okur)
        o["subtitlesformat"] = "srt/vtt/best" if ff else "vtt/srt/best"
    if probe:
        o["skip_download"] = True
        return o
    hh = int(yukseklik or 0)
    mod = (mod or "mp4").lower()
    b = float(kesit.get("bas") or 0) if kesit else 0.0
    e = float(kesit.get("son") or 0) if kesit else 0.0
    if mod in ("m4a", "mp3") and ff:
        # sadece ses
        o["format"] = "ba[acodec^=mp4a]/ba/b"
        o["postprocessors"] = [{
            "key": "FFmpegExtractAudio",
            "preferredcodec": "m4a" if mod == "m4a" else "mp3",
            "preferredquality": "192",
        }]
        o["ffmpeg_location"] = ffmpeg_bin
        return o
    if mod in ("m4a", "mp3") and not ff:
        # ffmpeg yok: sadece ses akisini indir (uzanti m4a olarak kalir)
        o["format"] = "ba[acodec^=mp4a][ext=m4a]/ba[acodec^=mp4a]/ba/b"
        return o
    if ff:
        o["ffmpeg_location"] = ffmpeg_bin
        hh_s = ("[height<=%d]" % hh) if hh else ""
        if mod == "mkv":
            # mkv her kodegi kopyalar
            o["merge_output_format"] = "mkv"
            o["format"] = ("bv*%s+ba/b%s/b" % (hh_s, hh_s))
        else:
            # ffmpeg 3.3.2 opus/vp9'u mp4'e kopyalayamaz. Once H.264+AAC iste.
            o["merge_output_format"] = "mp4/mkv"
            o["format"] = (
                "bv*%s[vcodec^=avc1]+ba[acodec^=mp4a]/"
                "b%s[ext=mp4]/"
                "bv*%s+ba/b%s/b" % (hh_s, hh_s, hh_s, hh_s)
            )
    else:
        # ffmpeg yok: tek dosyada sesi gomulu olan formati sec
        if hh:
            o["format"] = ("best[height<=%d][ext=mp4]/best[height<=%d]"
                           "[protocol^=http]/best[height<=%d]/best" % (hh, hh, hh))
        else:
            o["format"] = "best[ext=mp4]/best[protocol^=http]/best"
    if (b or e) and not probe:
        def _kes(info, ydl):
            return [{"start_time": b, "end_time": e if e else None}]
        o["download_ranges"] = _kes
        o["force_keyframes_at_cuts"] = False
    if cb is not None:
        def hook(d):
            try:
                if d.get("status") == "downloading":
                    tot = (d.get("total_bytes")
                           or d.get("total_bytes_estimate") or 0)
                    dn = d.get("downloaded_bytes") or 0
                    etap = "Indiriliyor"
                    if not tot:
                        etap = "Indiriliyor %.1f MB" % (dn / 1048576.0)
                    cb.onProgress(dn * 100.0 / tot if tot else 0.0,
                                  dn / 1048576.0,
                                  (tot / 1048576.0) if tot else 0.0,
                                  (d.get("speed") or 0) / 1048576.0,
                                  int(d.get("eta") or 0), etap)
                elif d.get("status") == "finished":
                    cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Birlestiriliyor")
            except Exception:
                pass
        o["progress_hooks"] = [hook]
    return o


_DIL_AD = {"tr": "Turkce", "en": "Ingilizce", "de": "Almanca",
           "fr": "Fransizca", "ar": "Arapca", "es": "Ispanyolca",
           "ru": "Rusca", "it": "Italyanca", "az": "Azerice"}


def _dil_ad(dil):
    k = (dil or "").split("-")[0].lower()
    return _DIL_AD.get(k, k.upper() or dil)


def _altyazi_listesi(info):
    """YouTube'un alt yazi dillerini listeler (elle + otomatik).

    Ayni dil hem elle hem otomatik varsa ELLE olan tercih edilir.
    """
    out = {}
    for kaynak, oto in (("subtitles", 0), ("automatic_captions", 1)):
        for dil, bicimler in (info.get(kaynak) or {}).items():
            if not dil or dil in ("live_chat", "none"):
                continue
            if dil in out and out[dil]["oto"] == 0:
                continue          # elle yazilan varken otomatige dusme
            if dil in out and oto == 1:
                continue
            ext = ""
            for b in (bicimler or []):
                e = (b.get("ext") or "").lower()
                if e in ("srt", "vtt"):
                    ext = e
                    break
            out[dil] = {"dil": dil, "oto": oto, "bicim": ext,
                        "ad": _dil_ad(dil) + (" (otomatik)" if oto else "")}
    # elle yazilanlar once, sonra dil koduna gore
    return sorted(out.values(), key=lambda x: (x["oto"], x["dil"]))


def ytdlp_info(url, hj="", workdir="", ffmpeg_bin=""):
    try:
        yt_dlp = _yt()
    except Exception as e:
        return _j({"hata": "yt-dlp yok: %s" % e})
    try:
        with yt_dlp.YoutubeDL(
                _ydl_opts(workdir or ".", hj, probe=True,
                          ffmpeg_bin=ffmpeg_bin)) as y:
            info = y.extract_info(url, download=False)
    except Exception as e:
        return _j({"hata": "%s: %s" % (type(e).__name__, str(e)[:400])})
    liste_bilgi = {"playlist": False, "adet": 1, "liste_baslik": ""}
    if info.get("_type") == "playlist":
        e = [x for x in (info.get("entries") or []) if x]
        liste_bilgi = {"playlist": True, "adet": len(e),
                       "liste_baslik": info.get("title") or ""}
        if e:
            info = e[0]
    sure = info.get("duration") or 0
    fmts = [f for f in (info.get("formats") or []) if f.get("format_id")]
    vid = [f for f in fmts if (f.get("height") or 0) > 0
           and f.get("vcodec") not in (None, "none")]
    sec = []
    for hh in sorted({int(f["height"]) for f in vid}, reverse=True)[:10]:
        f = sorted([x for x in vid if int(x["height"]) == hh],
                   key=lambda z: -(z.get("tbr") or 0))[0]
        b = f.get("filesize") or f.get("filesize_approx") or 0
        mb = (b / 1048576.0) if b else (
            (f.get("tbr") or 0) * 1000 / 8 * sure / 1048576.0 if sure else 0)
        sec.append({"etiket": "%dp" % hh, "kalite": hh,
                    "kbps": int(f.get("tbr") or 0), "hiz": "",
                    "mb": round(mb, 1) if mb else None, "ses": "gomulu",
                    "ses_dil": "gomulu", "ses_grup": "",
                    "fps": f.get("fps") or "", "url": url})
    if not sec:
        sec.append({"etiket": "En iyi", "kalite": 0, "kbps": 0, "hiz": "",
                    "mb": None, "ses": "gomulu", "ses_dil": "?",
                    "ses_grup": "", "fps": "", "url": url})
    kapak = info.get("thumbnail") or ""
    return _j({"tur": "yt", "baslik": info.get("title"),
               "playlist": liste_bilgi["playlist"],
               "adet": liste_bilgi["adet"],
               "liste_baslik": liste_bilgi["liste_baslik"],
               "kapak": kapak, "sure": sure or None,
               "drm": bool(info.get("__has_drm")),
               "live": bool(info.get("is_live")),
               "altyazilar": _altyazi_listesi(info),
               "ffmpeg": _ff_calisir(ffmpeg_bin),
               "secenekler": sec, "ses_gruplari": []})


_BW_DESTEK = {}
_FF_CALISIR = {}
_FF_SURUM = {}


def _ff_calisir(ff, timeout=15):
    """ffmpeg GERCEKTEN calisiyor mu? (onbellekli)

    Sadece `os.path.isfile` kontrolu yetmez: Android 10+ yazilabilir
    klasorden, bazi cihazlarda ise APK'nin nativeLibraryDir kopyasindan da
    program calistirilamaz. Dosya var ama exec edemiyorsa yt-dlp
    "merging of multiple formats but ffmpeg is not installed" hatasi verir.
    Bu yuzden bir kez `-version` calistirip sonucu hatirliyoruz.
    """
    if not ff:
        return False
    if ff in _FF_CALISIR:
        return _FF_CALISIR[ff]
    ok = False
    try:
        if os.path.isfile(ff):
            r = subprocess.run([ff, "-version"], capture_output=True,
                               text=True, timeout=timeout)
            metin = (r.stdout or "") + (r.stderr or "")
            ok = (r.returncode == 0 and "ffmpeg version" in metin)
            if ok:
                _FF_SURUM[ff] = metin.splitlines()[0][:120]
    except Exception:
        ok = False
    _FF_CALISIR[ff] = ok
    return ok


def ffmpeg_durum(ff=""):
    """Tanı ekrani icin: ffmpeg calisiyor mu, surumu ne, hata ne?"""
    ok = _ff_calisir(ff)
    return _j({"var": bool(ff and os.path.isfile(ff)), "calisir": ok,
               "surum": _FF_SURUM.get(ff, ""), "yol": ff or ""})


def _bw_destek(ff):
    """Gomulu ffmpeg http protokolunde -bandwidth destekliyor mu? (onbellekli)"""
    if ff in _BW_DESTEK:
        return _BW_DESTEK[ff]
    ok = False
    try:
        r = subprocess.run([ff, "-hide_banner", "-h", "protocol=http"],
                           capture_output=True, text=True, timeout=20)
        ok = "bandwidth" in ((r.stdout or "") + (r.stderr or "")).lower()
    except Exception:
        ok = False
    _BW_DESTEK[ff] = ok
    return ok


def _ffmpeg_hls(vurl, aurl, h, ff, cikti, cb, sure=0.0, mod="mp4",
                bas=0.0, son=0.0, altyazi="", hiz=0):
    """HLS'i dogrudan ffmpeg ile indirir: AES-128, ayri ses, alt yazi hepsi cozulur."""
    kapsam = getattr(cb, "kapsam", "") or ""
    ua = h.get("User-Agent", UA)
    hdr = "".join("%s: %s\r\n" % (k, v) for k, v in h.items()
                  if k.lower() not in ("user-agent",))
    cmd = [ff, "-hide_banner", "-nostdin", "-y", "-loglevel", "warning",
           "-user_agent", ua]
    if hdr.strip():
        cmd += ["-headers", hdr]
    if hiz and int(hiz) > 0 and _bw_destek(ff):
        # http protokolunun bant genisligi (bayt/sn). AES parcalari da kapsar.
        # Bu ffmpeg desteklemiyorsa secenek EKLENMEZ: aksi halde komut tamamen
        # basarisiz olurdu.
        cmd += ["-bandwidth", str(int(hiz) * 1024)]
    if bas and bas > 0:
        cmd += ["-ss", "%.3f" % bas]
    cmd += ["-i", vurl]
    if aurl:
        cmd += ["-i", aurl]
    alt = bool(altyazi and os.path.isfile(altyazi))
    if alt:
        cmd += ["-i", altyazi]
    mod = (mod or "mp4").lower()
    if mod in ("m4a", "mp3"):
        cmd += ["-vn", "-map", ("1:a:0?" if aurl else "0:a:0?")]
        if mod == "m4a":
            cmd += ["-c:a", "aac", "-b:a", "192k", "-f", "mp4"]
        else:
            cmd += ["-c:a", "libmp3lame", "-b:a", "192k", "-f", "mp3"]
    else:
        cmd += ["-map", "0:v:0?"]
        cmd += (["-map", "1:a:0?"] if aurl else ["-map", "0:a:0?"])
        cmd += ["-c", "copy"]
        if mod != "mkv":
            cmd += ["-movflags", "+faststart"]
    if alt:
        # altyaziyi gom (yalnizca mkv/mp4 uyumlu)
        cmd += ["-map", ("2:s:0" if (aurl and altyazi) else
                         ("1:s:0" if altyazi else "0:s:0"))]
        cmd += ["-c:s", "srt" if mod != "mp4" else "mov_text"]
    if son and son > (bas or 0):
        cmd += ["-t", "%.3f" % (son - (bas or 0))]
    cmd += [
            "-progress", "pipe:1", "-nostats", cikti]
    p = subprocess.Popen(cmd, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                         universal_newlines=True, bufsize=1)
    try:
        for satir in p.stdout:
            if _iptal_mi(kapsam):
                try:
                    p.kill()
                except Exception:
                    pass
                raise RuntimeError("IPTAL:iptal")
            s = (satir or "").strip()
            if s.startswith("out_time_us=") or s.startswith("out_time_ms="):
                try:
                    deger = int(s.split("=", 1)[1])
                    # ffmpeg 3.x out_time_us, 4+ out_time_ms (mikrosaniye) verir
                    sn = deger / 1000000.0
                    if s.startswith("out_time_ms=") and sn > 100000:
                        sn = deger / 1000.0
                    if sure:
                        pct = max(0.0, min(99.0, sn / sure * 100.0))
                        cb.onProgress(round(pct, 1), 0.0, sure / 60.0, 0.0,
                                      max(0, int(sure - sn)),
                                      "Indiriliyor %d:%02d" % (int(sn) // 60, int(sn) % 60))
                    else:
                        # sure bilinmiyor: en azindan gecen sure gorunsun
                        cb.onProgress(0.0, 0.0, 0.0, 0.0, 0,
                                      "Indiriliyor %d:%02d" % (int(sn) // 60, int(sn) % 60))
                except Exception:
                    pass
            elif s.startswith("progress=") and s.endswith("end"):
                break
        p.wait(timeout=7200)
    except Exception:
        try:
            p.kill()
        except Exception:
            pass
        raise
    if p.returncode != 0 or not os.path.isfile(cikti):
        hata = ""
        try:
            hata = (p.stderr.read() or "")[-400:]
        except Exception:
            pass
        raise RuntimeError("ffmpeg: " + (hata or "bilinmeyen hata"))
    return cikti


"""MPEG-TS birlestirici (ffmpeg olmadan video+ses tek dosya).

Iki ayri TS dosyasini (video, ses) TEK bir TS'ye, PTS'e gore siralayarak
birlestirir. Boylece:
  * tek dosya olur (.ts)
  * SES ve GORUNTU birlikte olur (eski "bayt bayt ekle" yontemi sessiz
    dosya uretiyordu: iki ayri program/PID seti, oynaticilar ilkini aliyordu)
"""

_PID_PMT = 0x1000
_PID_VIDEO = 0x0100
_PID_AUDIO = 0x0101


def _ts_paketler(veri):
    for i in range(0, len(veri) - 187, 188):
        if veri[i] == 0x47:
            yield veri[i:i + 188]


def _ts_pid(p):
    return ((p[1] & 0x1F) << 8) | p[2]


def _ts_pusi(p):
    return bool(p[1] & 0x40)


def _ts_yuk(p):
    """(yuk_baslangici, yuk) veya None."""
    if not (p[3] & 0x10):        # payload yok
        return None
    af = p[3] & 0x20
    if af:
        afl = p[4]
        bas = 5 + afl
    else:
        bas = 4
    if bas >= 188:
        return None
    return bas, p[bas:]


def _ts_es_bul(yol, limit=188 * 4000):
    """Dosyadaki temel akis PID'lerini bulur: [(pid, stream_type)]."""
    try:
        with open(yol, "rb") as f:
            veri = f.read(limit)
    except Exception:
        return []
    pmt_pid = None
    for p in _ts_paketler(veri):
        if _ts_pid(p) != 0 or not _ts_pusi(p):
            continue
        y = _ts_yuk(p)
        if not y:
            continue
        bas, bolum = y
        ptr = bolum[0] if bolum else 0
        sec = bolum[1 + ptr:]
        if len(sec) < 12 or sec[0] != 0x00:
            continue
        seclen = ((sec[1] & 0x0F) << 8) | sec[2]
        govde = sec[8:3 + seclen - 4]
        for i in range(0, len(govde) - 3, 4):
            prog = (govde[i] << 8) | govde[i + 1]
            pid = ((govde[i + 2] & 0x1F) << 8) | govde[i + 3]
            if prog != 0:
                pmt_pid = pid
                break
        if pmt_pid is not None:
            break
    if pmt_pid is None:
        return []
    for p in _ts_paketler(veri):
        if _ts_pid(p) != pmt_pid or not _ts_pusi(p):
            continue
        y = _ts_yuk(p)
        if not y:
            continue
        bas, bolum = y
        ptr = bolum[0] if bolum else 0
        sec = bolum[1 + ptr:]
        if len(sec) < 16 or sec[0] != 0x02:
            continue
        seclen = ((sec[1] & 0x0F) << 8) | sec[2]
        ifo = ((sec[10] & 0x0F) << 8) | sec[11]
        i = 12 + ifo
        son = 3 + seclen - 4
        esler = []
        while i + 5 <= min(son, len(sec)):
            tip = sec[i]
            pid = ((sec[i + 1] & 0x1F) << 8) | sec[i + 2]
            eilen = ((sec[i + 3] & 0x0F) << 8) | sec[i + 4]
            esler.append((pid, tip))
            i += 5 + eilen
        return esler
    return []


def _ts_pts(p):
    """PUSI paketinden PTS (90 kHz) veya None."""
    y = _ts_yuk(p)
    if not y:
        return None
    bas, bolum = y
    if len(bolum) < 14 or bolum[0:3] != b"\x00\x00\x01":
        return None
    bayrak = bolum[7]
    if not (bayrak & 0x80):
        return None
    b = bolum[9:14]
    if len(b) < 5:
        return None
    pts = (((b[0] >> 1) & 0x07) << 30) | (b[1] << 22) | \
          (((b[2] >> 1) & 0x7F) << 15) | (b[3] << 7) | ((b[4] >> 1) & 0x7F)
    return pts


def _ts_birimler(yol, pid, cikti_pid):
    """(pts, [paketler]) birimleri — PUSI'den sonraki PUSI'ye kadar."""
    with open(yol, "rb") as f:
        birim = None
        while True:
            p = f.read(188)
            if len(p) < 188:
                break
            if p[0] != 0x47:
                continue
            if _ts_pid(p) != pid:
                continue
            if _ts_pusi(p):
                if birim:
                    yield birim
                pts = _ts_pts(p)
                birim = [pts if pts is not None else -1, [p]]
            elif birim is not None:
                birim[1].append(p)
        if birim:
            yield birim


def _ts_paket_yaz(p, out_pid, cc):
    """Paketi yeni PID ve sirayla artan CC ile dondurur."""
    b = bytearray(p)
    b[1] = (b[1] & 0xE0) | ((out_pid >> 8) & 0x1F)
    b[2] = out_pid & 0xFF
    b[3] = (b[3] & 0xF0) | cc[0]
    cc[0] = (cc[0] + 1) & 0x0F
    return bytes(b)


def _crc32_mpeg(veri):
    crc = 0xFFFFFFFF
    for x in veri:
        crc ^= x << 24
        for _ in range(8):
            crc = ((crc << 1) ^ 0x04C11DB7) if (crc & 0x80000000) else (crc << 1)
            crc &= 0xFFFFFFFF
    return crc


def _ts_baslik_paketleri(tipler):
    """PAT + PMT paketleri. tipler: [(out_pid, stream_type)]"""
    # PAT
    bolum = bytearray()
    bolum.append(0x00)                     # table_id
    bolum += b"\xB0\x0D"                   # section_length = 13
    bolum += b"\x00\x01"                   # transport_stream_id
    bolum += b"\xC1"                       # version 0, current
    bolum += b"\x00\x00"                   # section_number, last
    bolum += b"\x00\x01"                   # program_number 1
    bolum += bytes([0xE0 | ((_PID_PMT >> 8) & 0x1F), _PID_PMT & 0xFF])
    crc = _crc32_mpeg(bytes(bolum))
    bolum += crc.to_bytes(4, "big")
    pat = bytearray([0x47, 0x40, 0x00, 0x10, 0x00])
    pat += bolum
    pat += b"\xFF" * (188 - len(pat))

    # PMT
    pmt = bytearray()
    pmt.append(0x02)
    govde = bytearray()
    govde += b"\x00\x01"                   # program_number
    govde += b"\xC1\x00\x00"               # version, sec_no, last
    govde += b"\xE0" + bytes([(_PID_VIDEO >> 8) & 0x1F, _PID_VIDEO & 0xFF])
    govde += b"\xF0\x00"                   # program_info_length 0
    for pid, tip in tipler:
        govde += bytes([tip])
        govde += bytes([0xE0 | ((pid >> 8) & 0x1F), pid & 0xFF])
        govde += b"\xF0\x00"               # es_info_length 0
    seclen = len(govde) + 4
    pmt += bytes([0xB0 | ((seclen >> 8) & 0x0F), seclen & 0xFF])
    pmt += govde
    crc = _crc32_mpeg(bytes(pmt))
    pmt += crc.to_bytes(4, "big")
    pkt = bytearray([0x47, 0x40 | ((_PID_PMT >> 8) & 0x1F), _PID_PMT & 0xFF, 0x10, 0x00])
    pkt += pmt
    pkt += b"\xFF" * (188 - len(pkt))
    return bytes(pat), bytes(pkt)


def ts_birlestir(parcalar, cikti, ilerleme=None):
    """[(yol, "video"|"ses")] -> tek TS. Basarili ise cikti yolu doner."""
    isler = []
    for yol, tur in parcalar:
        es = _ts_es_bul(yol)
        if not es:
            raise RuntimeError("TS akisi okunamadi: " + os.path.basename(yol))
        # ilk uygun PID (video tercih)
        if tur == "video":
            uygun = [x for x in es if x[1] in (0x1B, 0x24, 0x02, 0x01, 0x10)]
            pid = (uygun or es)[0][0]
            tip = (uygun or es)[0][1]
            isler.append((yol, pid, _PID_VIDEO, tip))
        else:
            uygun = [x for x in es if x[1] in (0x0F, 0x11, 0x03, 0x04, 0x81, 0x87)]
            pid = (uygun or es)[0][0]
            tip = (uygun or es)[0][1]
            isler.append((yol, pid, _PID_AUDIO, tip))

    tipler = [(x[2], x[3]) for x in isler]
    pat, pmt = _ts_baslik_paketleri(tipler)

    uretici = []
    for yol, pid, cpid, tip in isler:
        uretici.append(_ts_birimler(yol, pid, cpid))

    cc = {_PID_VIDEO: [0], _PID_AUDIO: [0]}
    yazilan = 0
    tmp = cikti + ".ind"
    with open(tmp, "wb") as out:
        out.write(pat)
        out.write(pmt)
        # her ureticiden birer birim cek, PTS sirasina gore yaz
        mevcut = []
        for u in uretici:
            try:
                mevcut.append(next(u))
            except StopIteration:
                mevcut.append(None)
        son_pts = -1
        while any(x is not None for x in mevcut):
            # PTS'i olmayan birimler son PTS'i devralir
            for i, m in enumerate(mevcut):
                if m is not None and m[0] < 0:
                    m[0] = son_pts if son_pts >= 0 else 0
            aday = [i for i, m in enumerate(mevcut) if m is not None]
            i = min(aday, key=lambda k: mevcut[k][0])
            birim = mevcut[i]
            son_pts = max(son_pts, birim[0])
            cpid = isler[i][2]
            for p in birim[1]:
                out.write(_ts_paket_yaz(p, cpid, cc[cpid]))
            yazilan += 1
            try:
                mevcut[i] = next(uretici[i])
            except StopIteration:
                mevcut[i] = None
            if ilerleme and yazilan % 400 == 0:
                try:
                    ilerleme(yazilan)
                except Exception:
                    pass
    os.replace(tmp, cikti)
    return cikti




# ====================================================================
# TS -> MP4 (ffmpeg'siz, saf Python)
#
# Cihazda ffmpeg CALISTIRILAMIYOR (Android 10+ / nativeLibraryDir disinda
# exec yasak; gomulu ikili de baslamiyor). Bu yuzden Android'in
# MediaMuxer/MediaExtractor'i denendi: TS'den uretilen MP4'ler bazi
# cihazlarda "dosya oynatilamadi" / "mp4 cevrilemedi" veriyordu. 6.14'te
# son dosya ARTIK BU KODLA URETILIYOR: video (H.264) + ses (AAC/ADTS)
# TS'ten okunup dogrudan MP4'e yazilir. Cikti `ffmpeg -i` ve
# `framemd5` ile ffmpeg'in kendi remux'uyle BIREBIR ayni dogrulandi.
# Desteklenmeyen kodek (HEVC, AC-3...) -> RuntimeError; cagiran taraf
# .ts yoluna duser (veri kaybi yok).
# ====================================================================

_TSM_H264 = 0x1B
_TSM_HEVC = 0x24
_TSM_AAC = 0x0F

_TSM_SR = [96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050,
       16000, 12000, 11025, 8000, 7350]


# ---------------------------------------------------------------- TS okuma
def _tsm_paketler(veri):
    for i in range(0, len(veri) - 187, 188):
        if veri[i] == 0x47:
            yield veri[i:i + 188]


def _tsm_pid(p):
    return ((p[1] & 0x1F) << 8) | p[2]


def _tsm_pusi(p):
    return bool(p[1] & 0x40)


def _tsm_yuk(p):
    if not (p[3] & 0x10):
        return None
    if p[3] & 0x20:
        bas = 5 + p[4]
    else:
        bas = 4
    if bas >= 188:
        return None
    return p[bas:]


def _tsm_es_bul(yol, limit=188 * 4000):
    try:
        with open(yol, "rb") as f:
            veri = f.read(limit)
    except Exception:
        return []
    pmt_pid = None
    for p in _tsm_paketler(veri):
        if _tsm_pid(p) != 0 or not _tsm_pusi(p):
            continue
        y = _tsm_yuk(p)
        if not y:
            continue
        ptr = y[0]
        sec = y[1 + ptr:]
        if len(sec) < 12 or sec[0] != 0x00:
            continue
        seclen = ((sec[1] & 0x0F) << 8) | sec[2]
        govde = sec[8:3 + seclen - 4]
        for i in range(0, len(govde) - 3, 4):
            prog = (govde[i] << 8) | govde[i + 1]
            ppid = ((govde[i + 2] & 0x1F) << 8) | govde[i + 3]
            if prog != 0:
                pmt_pid = ppid
                break
        if pmt_pid is not None:
            break
    if pmt_pid is None:
        return []
    for p in _tsm_paketler(veri):
        if _tsm_pid(p) != pmt_pid or not _tsm_pusi(p):
            continue
        y = _tsm_yuk(p)
        if not y:
            continue
        ptr = y[0]
        sec = y[1 + ptr:]
        if len(sec) < 16 or sec[0] != 0x02:
            continue
        seclen = ((sec[1] & 0x0F) << 8) | sec[2]
        ifo = ((sec[10] & 0x0F) << 8) | sec[11]
        i = 12 + ifo
        son = 3 + seclen - 4
        esler = []
        while i + 5 <= min(son, len(sec)):
            tip = sec[i]
            epid = ((sec[i + 1] & 0x1F) << 8) | sec[i + 2]
            eilen = ((sec[i + 3] & 0x0F) << 8) | sec[i + 4]
            esler.append((epid, tip))
            i += 5 + eilen
        return esler
    return []


def _tsm_pts(b):
    if len(b) < 5:
        return None
    return (((b[0] >> 1) & 0x07) << 30) | (b[1] << 22) | \
           (((b[2] >> 1) & 0x7F) << 15) | (b[3] << 7) | ((b[4] >> 1) & 0x7F)


def _tsm_pes_baslik(g):
    if len(g) < 6 or g[0:3] != b"\x00\x00\x01":
        return None, None, b""
    if (g[6] & 0xC0) != 0x80:
        return None, None, g[6:]
    if len(g) < 9:
        return None, None, b""
    bayrak = g[7]
    hlen = g[8]
    p = d = None
    if bayrak & 0x80:
        p = _tsm_pts(g[9:14])
    if bayrak & 0x40:
        d = _tsm_pts(g[14:19])
    bas = 9 + hlen
    return p, d, g[bas:]


def _tsm_pid_tara(yol):
    """6.40: dosyadaki video/ses PID'lerini PES basligindan bulur.

    Donus: {pid: [tur, ilk_paket_sirasi, son_paket_sirasi, paket_sayisi]},
    `tur` = "v" (video) ya da "a" (ses). TUM dosya taranir.

    Neden: HLS parcalari farkli kodlayicilardan/CDN'lerden gelirse
    PAT/PMT yeniden yazilir ve **PID degisir**. Eskiden yalniz ilk PMT'deki
    PID okundugu icin dosya bir noktada bitmis gibi goruluyordu
    ("son 20 dakika yok, ileri sarinca sonraki bolume geciyor").
    """
    gorulen = {}
    blok = 188 * 4096
    with open(yol, "rb") as f:
        kalan = b""
        sira = 0
        while True:
            v = f.read(blok)
            if not v:
                break
            if kalan:
                v = kalan + v
            n = len(v)
            i = 0
            while i + 188 <= n:
                if v[i] != 0x47:
                    # hizalama bozuldu: 0x47...0x47 arayarak eski haline don
                    j = v.find(b"\x47", i + 1)
                    j2 = -1
                    while j != -1 and j + 188 <= n:
                        if v[j + 188] == 0x47:
                            j2 = j
                            break
                        j = v.find(b"\x47", j + 1)
                    if j2 == -1:
                        break
                    i = j2
                    continue
                b1 = v[i + 1]
                b3 = v[i + 3]
                if (b1 & 0x40) and (b3 & 0x10):
                    if b3 & 0x20:
                        bas = i + 5 + v[i + 4]
                    else:
                        bas = i + 4
                    if bas + 4 <= n and v[bas] == 0 and v[bas + 1] == 0 \
                            and v[bas + 2] == 1:
                        sid = v[bas + 3]
                        if 0xE0 <= sid <= 0xEF:
                            tur = "v"
                        elif 0xC0 <= sid <= 0xDF:
                            tur = "a"
                        else:
                            tur = ""
                        if tur:
                            pid = ((b1 & 0x1F) << 8) | v[i + 2]
                            g = gorulen.get(pid)
                            if g is None:
                                gorulen[pid] = [tur, sira, sira, 1]
                            else:
                                g[2] = sira
                                g[3] += 1
                sira += 1
                i += 188
            kalan = v[i:] if i < n else b""
    return gorulen


def _tsm_pid_sec(yol, tur):
    """6.40: bu akistan okunacak PID'ler (dosya sirasinda).

    Ayni turden birden fazla PID varsa: cakismayanlarin (sirayla gelenlerin)
    hepsi birlestirilir; cakisiyorsa (ayni anda iki paralel iz) en cok paket
    tasiyan kalir.
    """
    try:
        t = _tsm_pid_tara(yol)
    except Exception:
        return []
    hepsi = []
    for p, v in t.items():
        if v[0] == tur:
            hepsi.append((p, v[1], v[2], v[3]))
    if len(hepsi) <= 1:
        return [h[0] for h in hepsi]
    hepsi.sort(key=lambda x: -x[3])
    sec = [hepsi[0]]
    for p, ilk, son, adet in hepsi[1:]:
        uygun = True
        for _q, qil, qson, _a in sec:
            if not (son < qil or ilk > qson):
                uygun = False
                break
        if uygun:
            sec.append((p, ilk, son, adet))
    ms = sorted(sec, key=lambda x: x[1])
    return [x[0] for x in ms]


def _tsm_pes_uret(yol, pid):
    """TS dosyasindan PES birimleri uretir.

    6.40: `pid` bir kume/liste de olabilir (dosya ileride baska bir PID ile
    devam ediyorsa hepsi okunur) + okuma blok blok yapilir ve hizalama
    bozulursa 0x47 aranarak duzeltilir (eskiden bozulunca geri kalani
    sessizce atliyordu).
    """
    if isinstance(pid, int):
        pidler = {pid}
    else:
        pidler = set(pid)
    mevcut = None
    blok = 188 * 4096
    with open(yol, "rb") as f:
        kalan = b""
        while True:
            v = f.read(blok)
            if not v:
                break
            if kalan:
                v = kalan + v
            n = len(v)
            i = 0
            while i + 188 <= n:
                if v[i] != 0x47:
                    j = v.find(b"\x47", i + 1)
                    j2 = -1
                    while j != -1 and j + 188 <= n:
                        if v[j + 188] == 0x47:
                            j2 = j
                            break
                        j = v.find(b"\x47", j + 1)
                    if j2 == -1:
                        break
                    i = j2
                    continue
                b1 = v[i + 1]
                p = ((b1 & 0x1F) << 8) | v[i + 2]
                if p in pidler:
                    pkt = v[i:i + 188]
                    if b1 & 0x40:
                        if mevcut is not None:
                            yield mevcut
                            mevcut = None
                        y = _tsm_yuk(pkt)
                        if y is not None:
                            pt, dt, gov = _tsm_pes_baslik(y)
                            mevcut = {"pts": pt, "dts": dt,
                                      "parca": [gov], "pid": p}
                    elif mevcut is not None and mevcut["pid"] == p:
                        y = _tsm_yuk(pkt)
                        if y is not None:
                            mevcut["parca"].append(y)
                i += 188
            kalan = v[i:] if i < n else b""
    if mevcut is not None:
        yield mevcut


# ---------------------------------------------------------------- H.264
def _tsm_nal_bol(veri):
    nals = []
    n = len(veri)
    i = 0
    bas = -1
    while True:
        j = veri.find(b"\x00\x00\x01", i)
        if j < 0:
            break
        if bas >= 0:
            son = j
            if son > bas and veri[son - 1] == 0:
                son -= 1
            nals.append(veri[bas:son])
        bas = j + 3
        i = bas
    if 0 <= bas < n:
        nals.append(veri[bas:].rstrip(b"\x00"))
    return nals


class _TsmBit:
    def __init__(self, veri):
        self.v = veri
        self.i = 0

    def u(self, n):
        r = 0
        for _ in range(n):
            b = self.v[self.i >> 3]
            r = (r << 1) | ((b >> (7 - (self.i & 7))) & 1)
            self.i += 1
        return r

    def ue(self):
        z = 0
        while self.u(1) == 0:
            z += 1
        return (1 << z) - 1 + (self.u(z) if z else 0)

    def se(self):
        k = self.ue()
        return (k + 1) // 2 if k % 2 else -(k // 2)


def _tsm_sps(sps):
    """(genislik, yukseklik, profil, uyum, seviye)"""
    d = bytearray()
    sifir = 0
    for b in sps[1:]:
        if sifir == 2 and b == 3:
            sifir = 0
            continue
        d.append(b)
        sifir = sifir + 1 if b == 0 else 0
        if sifir > 2:
            sifir = 2
    d = bytes(d)
    profil, uyum, seviye = d[0], d[1], d[2]
    br = _TsmBit(d[3:])
    br.ue()
    if profil in (100, 110, 122, 244, 44, 83, 86, 118, 128, 138, 139, 134, 135):
        cf = br.ue()
        if cf == 3:
            br.u(1)
        br.ue()
        br.ue()
        br.u(1)
        if br.u(1):
            for k in range(8 if cf != 3 else 12):
                if br.u(1):
                    son = k // 2 if k < 6 else (k - 6) // 2
                    for _ in range(son):
                        br.ue()
                    br.i += 32 if k < 6 else 16
    br.ue()
    tip = br.ue()
    if tip == 0:
        br.ue()
    elif tip == 1:
        br.u(1)
        br.se()
        br.se()
        for _ in range(br.ue()):
            br.se()
    br.ue()
    br.u(1)
    w = br.ue() + 1
    h = br.ue() + 1
    fm = br.u(1)
    if not fm:
        br.u(1)
    br.u(1)
    kirp = None
    if br.u(1):
        kirp = (br.ue(), br.ue(), br.ue(), br.ue())
    gen = w * 16
    yuk = h * 16 * (2 - fm)
    if kirp:
        l, r, t, b2 = kirp
        gen -= 2 * (l + r)
        yuk -= 2 * (t + b2)
    return gen, yuk, profil, uyum, seviye


def _tsm_sps_hevc(sps):
    """HEVC SPS -> (gen, yuk, kroma, bd_luma, bd_chroma, profil12).

    profil12 = hvcC'nin general_profile_space..general_level_idc alani.
    """
    br = _TsmBit(sps[3:])            # RBSP bayt 0 = 4+3+1 bayraklari
    katman = (sps[2] >> 1) & 0x07    # sps_max_sub_layers_minus1
    p12 = bytes(sps[3:15])           # general_profile_tier_level (12 bayt)
    br.i = 96                        # 12 baytlik genel profil alani okundu
    if katman > 0:
        bayrak = []
        for _ in range(katman):
            bayrak.append((br.u(1), br.u(1)))
        for _ in range(katman, 8):
            br.u(2)
        for (ps, ls) in bayrak:
            if ps:
                br.i += 88
            if ls:
                br.i += 8
    br.ue()                          # sps_seq_parameter_set_id
    kroma = br.ue()
    if kroma == 3:
        br.u(1)
    gen = br.ue()
    yuk = br.ue()
    if br.u(1):                      # conformance_window_flag
        l, r, t, b = br.ue(), br.ue(), br.ue(), br.ue()
        alt = 1 if kroma in (0, 3) else 2
        gen -= (l + r) * alt
        yuk -= (t + b) * alt
    bd_l = br.ue() + 8
    bd_c = br.ue() + 8
    return gen, yuk, kroma, bd_l, bd_c, p12


class _TsmVK:
    def __init__(self, yol, pid, hevc=False):
        self.yol = yol
        self.pid = pid
        self.hevc = bool(hevc)
        self.vps = b""
        self.sps = b""
        self.pps = b""
        self.boyut = (0, 0)
        self.profil = (0x64, 0x00, 0x1F)
        self.kroma = 1
        self.bd_l = 8
        self.bd_c = 8
        self.p12 = b"\x00" * 12

    def ornekler(self):
        son_p = None
        son_fark = 3600
        for pes in _tsm_pes_uret(self.yol, self.pid):
            ham = b"".join(pes["parca"])
            if not ham:
                continue
            avcc = bytearray()
            anahtar = False
            for nal in _tsm_nal_bol(ham):
                if not nal:
                    continue
                if self.hevc:
                    if len(nal) < 2:
                        continue
                    t = (nal[0] >> 1) & 0x3F
                    if t == 32:
                        if not self.vps:
                            self.vps = bytes(nal)
                        continue
                    if t == 33:
                        if not self.sps:
                            self.sps = bytes(nal)
                            try:
                                b = _tsm_sps_hevc(self.sps)
                                self.boyut = (b[0], b[1])
                                self.kroma = b[2]
                                self.bd_l = b[3]
                                self.bd_c = b[4]
                                self.p12 = b[5]
                            except Exception:
                                pass
                        continue
                    if t == 34:
                        if not self.pps:
                            self.pps = bytes(nal)
                        continue
                    if t in (35, 39, 40):
                        continue
                    if 16 <= t <= 21:
                        anahtar = True
                else:
                    t = nal[0] & 0x1F
                    if t == 9:
                        continue
                    if t == 7:
                        if not self.sps:
                            self.sps = bytes(nal)
                            try:
                                b = _tsm_sps(self.sps)
                                self.boyut = (b[0], b[1])
                                self.profil = (b[2], b[3], b[4])
                            except Exception:
                                pass
                        continue
                    if t == 8:
                        if not self.pps:
                            self.pps = bytes(nal)
                        continue
                    if t == 5:
                        anahtar = True
                avcc += struct.pack(">I", len(nal))
                avcc += nal
            if not avcc:
                continue
            # 6.18: bazi akislarda PES basliginda PTS/DTS olmaz. Eskiden bu
            # ornegin zamani None kaliyor ve `d - vbas` TypeError atip TUM
            # birlestirmeyi dusuruyordu. Artik onceki kareden devam eder.
            pts, dts = pes["pts"], pes["dts"]
            if pts is None and dts is None:
                pts = (son_p + son_fark) if son_p is not None else 0
                dts = pts
            elif pts is None:
                pts = dts
            elif dts is None:
                dts = pts
            if son_p is not None and pts > son_p:
                son_fark = min(pts - son_p, 900000)
            son_p = pts
            yield {"pts": pts, "dts": dts,
                   "veri": bytes(avcc), "anahtar": anahtar}

    def avcc(self):
        s, p = self.sps, self.pps
        b = bytearray()
        b.append(1)
        b.append(s[1])
        b.append(s[2])
        b.append(s[3])
        b += b"\xff\xe1"
        b += struct.pack(">H", len(s)) + s
        b.append(1)
        b += struct.pack(">H", len(p)) + p
        return bytes(b)

    def hvcc(self):
        """HEVC konfigurasyon kutusu (hvcC)."""
        nallar = []
        for tip, nal in ((32, self.vps), (33, self.sps), (34, self.pps)):
            if nal:
                nallar.append((tip, nal))
        b = bytearray()
        b.append(1)
        b += self.p12
        b += b"\xf0\x00"                       # min_spatial_segmentation_idc = 0
        b += b"\xfc"                           # parallelismType = 0
        b += bytes([0xFC | (self.kroma & 0x03)])
        b += bytes([0xF8 | (max(0, self.bd_l - 8) & 0x07)])
        b += bytes([0xF8 | (max(0, self.bd_c - 8) & 0x07)])
        b += b"\x00\x00"                       # avgFrameRate
        b += b"\x0f"                           # lengthSizeMinusOne = 3
        b.append(len(nallar))
        for tip, nal in nallar:
            b += bytes([0x80 | tip])
            b += struct.pack(">H", 1)
            b += struct.pack(">H", len(nal)) + nal
        return bytes(b)


# ---------------------------------------------------------------- AAC
class _TsmAK:
    def __init__(self, yol, pid):
        self.yol = yol
        self.pid = pid
        self.sr = 44100
        self.kanal = 2
        self.profil = 2
        self.sridx = 4
        self.hazir = False

    def ornekler(self):
        """(pes_pts, data) — pes_pts sadece o PES'in ilk karesinde."""
        tampon = b""
        for pes in _tsm_pes_uret(self.yol, self.pid):
            d = tampon + b"".join(pes["parca"])
            i = 0
            ilk = True
            while len(d) - i >= 7:
                if d[i] != 0xFF or (d[i + 1] & 0xF0) != 0xF0:
                    i += 1
                    continue
                koruma = d[i + 1] & 0x01
                uzun = ((d[i + 3] & 0x03) << 11) | (d[i + 4] << 3) | \
                       ((d[i + 5] >> 5) & 0x07)
                bas = 7 if koruma else 9
                if uzun < bas or i + uzun > len(d):
                    break
                if not self.hazir:
                    self.sridx = (d[i + 2] >> 2) & 0x0F
                    self.kanal = ((d[i + 2] & 0x01) << 2) | \
                                 ((d[i + 3] >> 6) & 0x03)
                    self.profil = ((d[i + 2] >> 6) & 0x03) + 1
                    self.sr = _TSM_SR[self.sridx] if self.sridx < len(_TSM_SR) else 44100
                    self.hazir = True
                yield (pes["pts"] if ilk else None), d[i + bas:i + uzun]
                ilk = False
                i += uzun
            tampon = d[i:]

    def asc(self):
        return bytes([(self.profil << 3) | (self.sridx >> 1),
                      ((self.sridx & 1) << 7) | (self.kanal << 3)])


# ---------------------------------------------------------------- MP4
def _mp4_b32(v):
    return struct.pack(">I", v & 0xFFFFFFFF)


def _mp4_b16(v):
    return struct.pack(">H", v & 0xFFFF)


def _mp4_box(t, icerik):
    return _mp4_b32(8 + len(icerik)) + t + icerik


def _mp4_desc(tag, icerik):
    n = len(icerik)
    if n < 128:
        return bytes([tag, n]) + icerik
    return bytes([tag, 0x80, 0, 0, 0]) + _mp4_b32(n) + icerik


def _mp4_rle(liste):
    """[(deger, sayi)]"""
    out = []
    for v in liste:
        if out and out[-1][0] == v:
            out[-1] = (v, out[-1][1] + 1)
        else:
            out.append((v, 1))
    return out


_MP4_MAT = (0x00010000, 0, 0, 0, 0x00010000, 0, 0, 0, 0x40000000)


def _mp4_tkhd(tid, sure_ms, gen, yuk, ses_mi, offset_ms):
    ic = bytearray()
    ic += b"\x00\x00\x00\x07"
    ic += _mp4_b32(0) + _mp4_b32(0) + _mp4_b32(tid) + _mp4_b32(0)
    ic += _mp4_b32(sure_ms)
    ic += b"\x00" * 8
    ic += _mp4_b16(0) + _mp4_b16(0)
    ic += _mp4_b16(0x0100 if ses_mi else 0) + _mp4_b16(0)
    for m in _MP4_MAT:
        ic += _mp4_b32(m)
    ic += _mp4_b32(gen << 16) + _mp4_b32(yuk << 16)
    return _mp4_box(b"tkhd", bytes(ic))


def _mp4_elst(media_time, sure_ms):
    ic = b"\x00\x00\x00\x00" + _mp4_b32(1)
    ic += _mp4_b32(sure_ms) + _mp4_b32(media_time) + _mp4_b32(0x00010000)
    return _mp4_box(b"edts", _mp4_box(b"elst", ic))


def _mp4_elst_kip(bos_ms, media_time, sure_ms):
    """6.39: edit list — [bos_ms bos duzenleme] + [media_time'dan sure_ms].

    `bos_ms > 0` ise iz, film kesim noktasindan `bos_ms` kadar SONRA baslar
    (bos duzenleme, media_time = -1). "Hicbir sey yok" durumunda bos doner.
    """
    if bos_ms <= 0 and media_time <= 0:
        return b""
    if bos_ms <= 0:
        return _mp4_elst(media_time, sure_ms)
    ic = bytearray()
    ic += b"\x00\x00\x00\x00" + _mp4_b32(2)
    ic += _mp4_b32(bos_ms) + _mp4_b32(0xFFFFFFFF) + _mp4_b32(0x00010000)
    ic += _mp4_b32(sure_ms) + _mp4_b32(media_time) + _mp4_b32(0x00010000)
    return _mp4_box(b"edts", _mp4_box(b"elst", bytes(ic)))


def _mp4_edts(offset_ms, sure_ms):
    if offset_ms <= 0:
        return b""
    ic = bytearray()
    ic += b"\x00\x00\x00\x00" + _mp4_b32(2)
    ic += _mp4_b32(offset_ms) + _mp4_b32(0xFFFFFFFF) + _mp4_b32(0x00010000)
    ic += _mp4_b32(offset_ms + sure_ms) + _mp4_b32(0) + _mp4_b32(0x00010000)
    return _mp4_box(b"edts", _mp4_box(b"elst", bytes(ic)))


def _mp4_mdhd(ts, sure):
    ic = b"\x00\x00\x00\x00" + _mp4_b32(0) + _mp4_b32(0) + _mp4_b32(ts) + _mp4_b32(sure)
    ic += b"\x55\xC4\x00\x00"
    return _mp4_box(b"mdhd", ic)


def _mp4_hdlr(tur, ad):
    ic = b"\x00\x00\x00\x00" + _mp4_b32(0) + tur + b"\x00" * 12 + ad + b"\x00"
    return _mp4_box(b"hdlr", ic)


def _mp4_dinf():
    return _mp4_box(b"dinf", _mp4_box(b"dref", b"\x00\x00\x00\x00" + _mp4_b32(1) +
                              _mp4_box(b"url ", b"\x00\x00\x00\x01")))


def _mp4_stsd(ent):
    return _mp4_box(b"stsd", b"\x00\x00\x00\x00" + _mp4_b32(1) + ent)


def _mp4_avc1(avcc, w, h):
    d = b"\x00" * 6 + _mp4_b16(1) + b"\x00" * 16
    d += _mp4_b16(w) + _mp4_b16(h)
    d += _mp4_b32(0x00480000) + _mp4_b32(0x00480000) + _mp4_b32(0)
    d += _mp4_b16(1) + b"\x00" * 32 + _mp4_b16(0x0018) + _mp4_b16(0xFFFF)
    d += _mp4_box(b"avcC", avcc)
    return _mp4_box(b"avc1", d)


def _mp4_hvc1(hvcc, w, h):
    d = b"\x00" * 6 + _mp4_b16(1) + b"\x00" * 16
    d += _mp4_b16(w) + _mp4_b16(h)
    d += _mp4_b32(0x00480000) + _mp4_b32(0x00480000) + _mp4_b32(0)
    d += _mp4_b16(1) + b"\x00" * 32 + _mp4_b16(0x0018) + _mp4_b16(0xFFFF)
    d += _mp4_box(b"hvcC", hvcc)
    return _mp4_box(b"hvc1", d)


def _mp4_mp4a(sr, kanal, asc, kanal_sayisi=2):
    es = bytearray()
    es += _mp4_b16(1) + b"\x00"
    dcd = bytearray()
    dcd.append(0x40)
    dcd.append(0x15)
    dcd += b"\x00\x00\x00"
    dcd += _mp4_b32(128000) + _mp4_b32(96000)
    dcd += _mp4_desc(0x05, asc)
    es += _mp4_desc(0x04, bytes(dcd))
    es += _mp4_desc(0x06, b"\x02")
    esds = _mp4_box(b"esds", b"\x00\x00\x00\x00" + _mp4_desc(0x03, bytes(es)))
    d = b"\x00" * 6 + _mp4_b16(1)
    d += _mp4_b16(0) + _mp4_b16(0) + _mp4_b32(0)
    d += _mp4_b16(kanal) + _mp4_b16(16) + _mp4_b16(0) + _mp4_b16(0)
    d += _mp4_b32(sr << 16)
    d += esds
    return _mp4_box(b"mp4a", d)


def ts_mp4(video, ses, cikti, ilerleme=None, kapsam="", kirp=None):
    """video.ts (+ses.ts) -> tek mp4. Basarili ise cikti yolu.

    6.17: `ilerleme(okunan_bayt, toplam_bayt)` ile yuzde bildirilir ve
    `kapsam` (URL) verilirse birleştirme SIRASINDA da Durdur calisir.
    """
    es_v = _tsm_es_bul(video)
    if not es_v:
        raise RuntimeError("TS akisi okunamadi: " + os.path.basename(video))
    vpid = None
    hevc = False
    for pid, tip in es_v:
        if tip == _TSM_H264:
            vpid = pid
            break
    if vpid is None:
        # 6.18: HEVC (H.265) de desteklenir
        for pid, tip in es_v:
            if tip == _TSM_HEVC:
                vpid = pid
                hevc = True
                break
    if vpid is None:
        raise RuntimeError("video kodegi H.264/HEVC degil (" +
                           ",".join("0x%02X" % t for _, t in es_v) + ")")
    # 6.40: dosya ileride BASKA bir PID ile devam ediyorsa (HLS parcalari
    # farkli kodlayicidan/CDN'den gelince PAT/PMT yeniden yazilir) hepsini
    # oku; tek PID okununca dosya orada "bitmis" gibi goruluyordu.
    vpidler = _tsm_pid_sec(video, "v") or [vpid]
    apid = None
    if ses:
        es_a = _tsm_es_bul(ses)
        for pid, tip in es_a:
            if tip == _TSM_AAC:
                apid = pid
                break
        if apid is None:
            raise RuntimeError("ses kodegi AAC(ADTS) degil (" +
                               (",".join("0x%02X" % t for _, t in es_a) or "yok") +
                               ")")
        apidler = _tsm_pid_sec(ses, "a") or [apid]
    else:
        for pid, tip in es_v:
            if tip == _TSM_AAC:
                apid = pid
                break
        apidler = (_tsm_pid_sec(video, "a") or [apid]) if apid else None

    vk = _TsmVK(video, vpidler, hevc)
    ak = _TsmAK(ses or video, apidler) if apidler else None
    toplam = 0
    try:
        toplam = os.path.getsize(video)
        if ses:
            toplam += os.path.getsize(ses)
    except Exception:
        toplam = 0
    return _mp4_yaz(vk, ak, cikti, ilerleme=ilerleme, kapsam=kapsam,
                    toplam=toplam, kirp=kirp)




def _zaman_duzelt(tr):
    """6.18: DTS artan, PTS >= DTS olacak sekilde duzenler.

    Bazi HLS akislarinda (kesinti/sahne gecisi olan parcalar) zaman damgasi
    geriye atlar ya da PTS < DTS olur. Eskiden bu "negatif zaman damgasi
    farki" hatasi verip TUM MP4 birlestirmesini dusuruyordu. Artik geriye
    atlayan kisim nominal kare suresi kadar ileri otelenir (video ikiye
    bolunmus gibi gorunmez, sure korunur).
    """
    d = tr["dts"]
    p = tr["pts"]
    n = len(d)
    if n < 2:
        return
    fark = 0
    for i in range(1, min(n, 16)):
        if d[i] > d[i - 1]:
            fark = d[i] - d[i - 1]
            break
    if fark <= 0:
        fark = 3600
    ek = 0
    onceki = None
    for i in range(n):
        d[i] += ek
        p[i] += ek
        if onceki is not None and d[i] <= onceki:
            ek += (onceki + fark) - d[i]
            d[i] += ek
            p[i] += ek
        onceki = d[i]
        if p[i] < d[i]:
            p[i] = d[i]


def _mp4_yaz(vk, ak, cikti, ilerleme=None, kapsam="", toplam=0, kirp=None):
    """`kirp` = {"bas": sn, "son": sn} (film basindan, saniye).

    Baslangic: kareler SILINMEZ (B-kareli akista kod cozme bozulur); edit
    list (elst media_time) ile ilk `bas` saniye ATLANIR. Bitis: `son`dan
    sonraki ornekler hic yazilmaz. Boylece yeniden kodlama olmadan tam
    sayilabilecek bir kesim olusur.
    """
    kb90 = int(round(float((kirp or {}).get("bas") or 0) * 90000))
    ks90 = int(round(float((kirp or {}).get("son") or 0) * 90000))
    if kb90 < 0:
        kb90 = 0
    if ks90 < 0:
        ks90 = 0
    gecici = cikti + ".ind"
    f = open(gecici, "wb")
    try:
        f.write(_mp4_box(b"ftyp", b"isom" + _mp4_b32(512) + b"isomiso2avc1mp41"))
        mdat_bas = f.tell()
        f.write(_mp4_b32(0) + b"mdat")

        vg = vk.ornekler()
        ag = ak.ornekler() if ak else None
        v0 = next(vg, None)
        a0 = next(ag, None) if ag else None
        if v0 is None:
            raise RuntimeError("video ornegi bulunamadi")
        vbas = v0["dts"] if v0["dts"] is not None else v0["pts"]
        if vbas is None:
            raise RuntimeError("video zaman damgasi yok")
        a0_pts = a0[0] if a0 else None
        gbas = vbas
        if a0_pts is not None and a0_pts < gbas:
            gbas = a0_pts
        sr = ak.sr if ak else 0

        vt = {"ts": 90000, "sizes": [], "dts": [], "pts": [], "anahtar": [],
              "chunks": [], "acik": None}
        at = {"ts": sr or 1, "sizes": [], "dts": [], "pts": [], "anahtar": [],
              "chunks": [], "acik": None} if ak else None

        def ac(tr, veri):
            pos = f.tell()
            c = tr["acik"]
            # 6.39: `c[1] >= 24` siniri kaldirildi (3000'e cikti). Artik ayni
            # zaman kovasindaki ornekler bitisik yazildigi icin chunk'lar
            # kendiliginden buyur; sinir sadece guvenlik icin.
            if c is None or c[1] >= 3000 or c[0] + c[2] != pos:
                c = [pos, 0, 0]
                tr["acik"] = c
                tr["chunks"].append(c)
            f.write(veri)
            c[1] += 1
            c[2] += len(veri)
            tr["sizes"].append(len(veri))

        aoff90 = (a0_pts - gbas) if a0_pts is not None else 0
        aoff_ts = (aoff90 * sr + 45000) // 90000 if sr else 0
        ai = 0
        yazilan = 0
        sayac = 0
        cur_v, cur_a = v0, a0

        # 6.39: ornekler ZAMAN KOVALARINA (1 sn) gore gruplanip yazilir.
        # Eskiden ornekler sirayla video/ses karisik yaziliyordu ve `ac()`
        # dosya konumu bitisik degilse yeni chunk actigi icin HER ORNEK ayri
        # chunk oluyordu. 45 dk'lik filmin stco tablosu: video ~67.000,
        # ses ~116.000 girdi. Ucuz TV / uydu oynaticilari bu tabloyu 16-bit
        # sayacla okudugu icin 40-45. dakikadan sonra goruntu donuyor (ses
        # devam ediyor). Artik bir kovada once tum video ornekleri bitisik,
        # sonra o kovanin ses ornekleri bitisik yazilir -> chunk sayisi
        # ~25 kat azalir, moov da kucuk olur.
        KOVA90 = 90000
        kova = None
        v_kova = []
        a_kova = []

        def _kova_v():
            for (_d, _p, _a, _veri) in v_kova:
                vt["dts"].append(_d)
                vt["pts"].append(_p)
                if _a:
                    vt["anahtar"].append(len(vt["sizes"]) + 1)
                ac(vt, _veri)
            del v_kova[:]

        def _kova_a():
            for (_d, _veri) in a_kova:
                at["dts"].append(_d)
                at["pts"].append(_d)
                ac(at, _veri)
            del a_kova[:]

        def _kova_bitir():
            # video once, ses sonra -> dosyada bitisik gruplar (tek chunk)
            _kova_v()
            _kova_a()

        while cur_v is not None or cur_a is not None:
            sayac += 1
            if (sayac & 255) == 0:
                # Durdur/iptal birleştirme sırasında da çalışsın
                if kapsam:
                    _iptal_kontrol(kapsam)
                if ilerleme and toplam > 0:
                    try:
                        ilerleme(yazilan, toplam)
                    except Exception:
                        pass
            # 6.21: bitis zamani gectiyse ornekleri yazma (kesit sonu)
            if ks90 > 0:
                if cur_v is not None:
                    dv = cur_v["dts"] if cur_v["dts"] is not None else cur_v["pts"]
                    if dv - vbas >= ks90:
                        cur_v = None
                if cur_a is not None:
                    if aoff90 + (ai * 1024 * 90000) // max(1, sr) >= ks90:
                        cur_a = None
                if cur_v is None and cur_a is None:
                    break
            v_t = None
            if cur_v is not None:
                d = cur_v["dts"] if cur_v["dts"] is not None else cur_v["pts"]
                v_t = d - vbas
            a_t = None
            if cur_a is not None:
                a_t = aoff90 + (ai * 1024 * 90000) // max(1, sr)
            if cur_a is None or (cur_v is not None and v_t <= a_t):
                d = cur_v["dts"] if cur_v["dts"] is not None else cur_v["pts"]
                p = cur_v["pts"] if cur_v["pts"] is not None else d
                kk = v_t // KOVA90
                if kova is None:
                    kova = kk
                elif kk != kova:
                    _kova_bitir()
                    kova = kk
                v_kova.append((d - vbas, p - vbas, cur_v["anahtar"], cur_v["veri"]))
                yazilan += len(cur_v["veri"])
                cur_v = next(vg, None)
            else:
                kk = a_t // KOVA90
                if kova is None:
                    kova = kk
                elif kk != kova:
                    _kova_bitir()
                    kova = kk
                a_kova.append((aoff_ts + ai * 1024, cur_a[1]))
                yazilan += len(cur_a[1])
                cur_a = next(ag, None)
                ai += 1
        _kova_bitir()

        if not vt["sizes"]:
            raise RuntimeError("video ornegi yazilamadi")
        _zaman_duzelt(vt)
        vt["stts"] = _mp4_stts(vt)
        vt["sure"] = _mp4_sure(vt)
        # B-kareli akislarda sunum zamani kodlama zamanini asabilir: sure
        # en gec sunum anini da kapsamali, yoksa son kare oynaticida duser.
        _sf = vt["stts"][0][1] if vt["stts"] else 3600
        _son_p = max(vt["pts"]) + _sf
        if _son_p > vt["sure"]:
            vt["sure"] = _son_p
        if at is not None and at["sizes"]:
            at["sure"] = len(at["sizes"]) * 1024
            # 1024 yerine gercek: bilinen sure
            at["stts"] = [(1024, len(at["sizes"]))]
        else:
            at = None

        # ---- edit list / kesit (6.39: iz bazli hesap) ----
        _orig_delay = min(vt["pts"]) if vt["pts"] else 0
        if _orig_delay < 0:
            _orig_delay = 0
        v_off = (vbas - gbas + 45) // 90
        a_off = (aoff90 + 45) // 90 if at is not None else 0
        v_ms = vt["sure"] * 1000 // 90000
        a_ms = (at["sure"] * 1000 // sr) if at is not None else 0
        kb_ms = kb90 * 1000 // 90000
        a_kip = 0
        a_sure_ms = 0
        a_bos_ms = 0

        if kb90 > 0:
            # KESIT (6.21/6.39): film basindan kb90 (90k) sonra baslar.
            # Video ve ses AYRI listelerden indiği icin ilk ornekleri
            # gbas'a gore FARKLI yerde olabilir (parca sinirlari ayni
            # degil). Her izin atlamasi/boslugu AYRI hesaplanir. Eskiden
            # ses icin `a_kip = kb90*sr/90000` yaziliyordu -> aoff90 yok
            # sayiliyordu -> 2. parcada ses sabit olarak kayiyordu.
            v_t0 = vbas - gbas
            v_atla90 = max(0, kb90 - v_t0)
            v_bos_ms = max(0, v_t0 - kb90) * 1000 // 90000
            v_mt = _orig_delay + v_atla90
            v_sure_ms = max(0, (vt["sure"] - _orig_delay - v_atla90) * 1000 // 90000)
            if at is not None:
                a_atla90 = max(0, kb90 - aoff90)
                a_bos_ms = max(0, aoff90 - kb90) * 1000 // 90000
                a_kip = int(round(a_atla90 * sr / 90000.0))
                a_sure_ms = max(0, (at["sure"] - a_kip) * 1000 // sr)
            film_ms = max(
                v_bos_ms + v_sure_ms,
                (a_bos_ms + a_sure_ms) if at is not None else 0
            )
            v_ed = _mp4_elst_kip(v_bos_ms, v_mt, v_sure_ms)
        else:
            # Kesit yok: eski davranis aynen (film bastan sona)
            v_delay = _orig_delay
            v_trim_ms = (vt["sure"] - v_delay) * 1000 // 90000
            film_ms = max(v_off + v_ms, (a_off + a_ms) if at else 0)
            v_ed = _mp4_elst(v_delay, v_trim_ms) if v_delay > 0 and v_off == 0 \
                else _mp4_edts(v_off, v_ms)

        moov = bytearray()
        mv = bytearray()
        mv += b"\x00\x00\x00\x00" + _mp4_b32(0) + _mp4_b32(0) + _mp4_b32(1000)
        mv += _mp4_b32(film_ms) + _mp4_b32(0x00010000) + _mp4_b16(0x0100) + _mp4_b16(0)
        mv += b"\x00" * 8
        for m in _MP4_MAT:
            mv += _mp4_b32(m)
        mv += b"\x00" * 24 + _mp4_b32(3 if at else 2)
        moov += _mp4_box(b"mvhd", bytes(mv))

        if not vk.sps or not vk.pps:
            raise RuntimeError("SPS/PPS bulunamadi (akista parametre kumesi yok)")
        if vk.hevc and not vk.vps:
            raise RuntimeError("VPS bulunamadi (HEVC parametre kumesi eksik)")
        w, h = vk.boyut
        if not w or not h:
            raise RuntimeError("video boyutu okunamadi (SPS bozuk)")
        girdi = _mp4_hvc1(vk.hvcc(), w, h) if vk.hevc \
            else _mp4_avc1(vk.avcc(), w, h)
        v_stbl = _mp4_stbl(_mp4_stsd(girdi), vt, _mp4_ctts(vt, True))
        v_minf = _mp4_box(b"minf", _mp4_box(b"vmhd", b"\x00\x00\x00\x01" + b"\x00" * 8)
                      + _mp4_dinf() + v_stbl)
        v_mdia = _mp4_box(b"mdia", _mp4_mdhd(90000, vt["sure"])
                      + _mp4_hdlr(b"vide", b"VideoHandler") + v_minf)
        moov += _mp4_box(b"trak", _mp4_tkhd(1, film_ms, w, h, False, v_off)
                     + v_ed + v_mdia)

        if at is not None:
            a_stbl = _mp4_stbl(_mp4_stsd(_mp4_mp4a(sr, ak.kanal, ak.asc())), at, None)
            a_minf = _mp4_box(b"minf", _mp4_box(b"smhd", b"\x00\x00\x00\x00"
                                        + b"\x00" * 4)
                          + _mp4_dinf() + a_stbl)
            a_mdia = _mp4_box(b"mdia", _mp4_mdhd(sr, at["sure"])
                          + _mp4_hdlr(b"soun", b"SoundHandler") + a_minf)
            if kb90 > 0:
                # 6.39: ses de ayni noktadan baslasin — ama sesin kendi ilk
                # ornegi videodan farkli yerdeyse (aoff90) o fark hesaba katilir
                a_ed = _mp4_elst_kip(a_bos_ms, a_kip, a_sure_ms)
            else:
                a_ed = _mp4_edts(a_off, a_ms)
            moov += _mp4_box(b"trak", _mp4_tkhd(2, film_ms, 0, 0, True, a_off)
                         + a_ed + a_mdia)

        mdat_son = f.tell()
        f.write(_mp4_box(b"moov", bytes(moov)))
        f.seek(mdat_bas)
        f.write(_mp4_b32(mdat_son - mdat_bas))
        f.flush()
    except Exception:
        try:
            f.close()
        except Exception:
            pass
        try:
            if os.path.isfile(gecici):
                os.remove(gecici)
        except Exception:
            pass
        raise
    finally:
        try:
            f.close()
        except Exception:
            pass
    os.replace(gecici, cikti)
    return cikti


def _mp4_sure(tr):
    d = tr["dts"]
    if len(d) < 2:
        return 3000
    return d[-1] + (d[-1] - d[-2] if d[-1] > d[-2] else 3000)


def _mp4_stts(tr):
    d = tr["dts"]
    n = len(d)
    if n == 0:
        return []
    delt = []
    for i in range(n - 1):
        x = d[i + 1] - d[i]
        delt.append(x if x > 0 else (delt[-1] if delt else 3000))
    delt.append(delt[-1] if delt else 3000)
    return _mp4_rle(delt)


def _mp4_ctts(tr, izin):
    fark = [p - d for p, d in zip(tr["pts"], tr["dts"])]
    if not fark or all(x == 0 for x in fark):
        return None
    if min(fark) < 0:
        if izin:
            raise RuntimeError("negatif zaman damgasi farki")
        return None
    return _mp4_rle(fark)


def _mp4_stbl(stsd, tr, ctts):
    parca = bytearray()
    parca += stsd
    ic = b"\x00\x00\x00\x00" + _mp4_b32(len(tr["stts"]))
    for dv, cn in tr["stts"]:          # (delta, adet) -> (adet, delta)
        ic += _mp4_b32(cn) + _mp4_b32(dv)
    parca += _mp4_box(b"stts", ic)
    if ctts:
        ic = b"\x00\x00\x00\x00" + _mp4_b32(len(ctts))
        for of, cn in ctts:            # (offset, adet) -> (adet, offset)
            ic += _mp4_b32(cn) + _mp4_b32(of)
        parca += _mp4_box(b"ctts", ic)
    if tr["anahtar"]:
        ic = b"\x00\x00\x00\x00" + _mp4_b32(len(tr["anahtar"]))
        for k in tr["anahtar"]:
            ic += _mp4_b32(k)
        parca += _mp4_box(b"stss", ic)
    # stsc
    ent = []
    for idx, ch in enumerate(tr["chunks"], start=1):
        cn = ch[1]
        if not ent or ent[-1][1] != cn:
            ent.append([idx, cn, 1])
    ic = b"\x00\x00\x00\x00" + _mp4_b32(len(ent))
    for ilk, cn, dsc in ent:
        ic += _mp4_b32(ilk) + _mp4_b32(cn) + _mp4_b32(dsc)
    parca += _mp4_box(b"stsc", ic)
    # stsz
    ic = b"\x00\x00\x00\x00" + _mp4_b32(0) + _mp4_b32(len(tr["sizes"]))
    for s in tr["sizes"]:
        ic += _mp4_b32(s)
    parca += _mp4_box(b"stsz", ic)
    # stco / co64
    buyuk = any(ch[0] > 0xFFFFFFF0 for ch in tr["chunks"])
    if buyuk:
        ic = b"\x00\x00\x00\x00" + _mp4_b32(len(tr["chunks"]))
        for ch in tr["chunks"]:
            ic += struct.pack(">Q", ch[0])
        parca += _mp4_box(b"co64", ic)
    else:
        ic = b"\x00\x00\x00\x00" + _mp4_b32(len(tr["chunks"]))
        for ch in tr["chunks"]:
            ic += _mp4_b32(ch[0])
        parca += _mp4_box(b"stco", ic)
    return _mp4_box(b"stbl", bytes(parca))


# ====================================================================
# 6.20: MP4 (fMP4 / duz) -> MP4 birlestirme — ffmpeg YOK, MediaMuxer YOK
#
# YouTube'un DASH dosyalari PARCALI (fragmented) MP4'dir (moof/trun) ve
# H.264 B-kare icerir. 6.7'den 6.19'a kadar bu parcalar Android'in
# MediaMuxer'i ile birlestiriliyordu. MediaMuxer ornek zamanlarinin ARTAN
# olmasini zorunlu tuttugu icin B-kareli akista karelerin bir kismi
# ELENIYORDU (olculdu: 22450 karenin 10057'si = %45). hdfilmcehennemi gibi
# siteler TS -> ts_mp4 yolundan gectigi icin onlar dogru uretiliyordu ve
# eski uydu alicilarinda ACILIYORDU.
#
# Bu bolum mp4 dosyalarini okuyup `_mp4_yaz()` yazicimizla yeniden yazar:
# DTS/PTS (ctts) dogru, avcC/hvcC/esds girdiden birebir korunur.
# ====================================================================

_M4_SR = [96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050,
          16000, 12000, 11025, 8000, 7350]


def _m4_boxlar(veri, bas, son):
    i = bas
    while i + 8 <= son:
        sz = struct.unpack_from(">I", veri, i)[0]
        typ = bytes(veri[i + 4:i + 8])
        hdr = 8
        if sz == 1:
            if i + 16 > son:
                break
            sz = struct.unpack_from(">Q", veri, i + 8)[0]
            hdr = 16
        elif sz == 0:
            sz = son - i
        if sz < hdr or i + sz > son + 8:
            break
        yield typ, i + hdr, min(i + sz, son)
        i += sz


def _m4_esds_asc(veri, bas=0):
    """esds kutusundan AudioSpecificConfig baytlarini cikarir."""
    p = bas + 4                      # version + flags
    n = len(veri)
    while p < n:
        etiket = veri[p]
        p += 1
        uz = 0
        for _ in range(4):
            if p >= n:
                return b""
            b = veri[p]
            p += 1
            uz = (uz << 7) | (b & 0x7F)
            if not (b & 0x80):
                break
        if p + uz > n:
            uz = n - p
        govde = veri[p:p + uz]
        if etiket == 0x03:            # ES_Descriptor
            if len(govde) < 3:
                return b""
            q = 3
            fl = govde[2]
            if fl & 0x80:
                q += 2
            if fl & 0x40:
                q += 1 + (govde[q] if q < len(govde) else 0)
            if fl & 0x20:
                q += 2
            a = _m4_esds_asc(b"\x00\x00\x00\x00" + govde[q:], 0)
            if a:
                return a
        elif etiket == 0x04:          # DecoderConfigDescriptor
            a = _m4_esds_asc(b"\x00\x00\x00\x00" + govde[13:], 0)
            if a:
                return a
        elif etiket == 0x05:          # DecoderSpecificInfo
            return bytes(govde)
        p += uz
    return b""


def _m4_asc_coz(asc):
    """(ornekleme hizi, kanal sayisi, profil)"""
    if not asc:
        return 44100, 2, 2
    b0 = asc[0]
    b1 = asc[1] if len(asc) > 1 else 0
    aot = (b0 >> 3) & 0x1F
    sfi = ((b0 & 0x07) << 1) | (b1 >> 7)
    kanal = (b1 >> 3) & 0x0F
    sr = _M4_SR[sfi] if sfi < len(_M4_SR) else 44100
    return sr, (kanal if 0 < kanal < 8 else 2), aot


class _M4Oku:
    """MP4 dosyasindan TEK izin orneklerini kodlama sirasinda okur."""

    def __init__(self, yol):
        self.yol = yol
        self.f = open(yol, "rb")
        self.n = os.path.getsize(yol)
        self.iz = None
        self.parcali = False
        self._trex = {}
        self._win_bas = -1
        self._win = b""

    # ------------------------------------------------ baslik / kutu
    def _baslik(self, off):
        self.f.seek(off)
        h = self.f.read(16)
        if len(h) < 8:
            return None
        sz = struct.unpack(">I", h[:4])[0]
        typ = h[4:8]
        hdr = 8
        if sz == 1:
            if len(h) < 16:
                return None
            sz = struct.unpack(">Q", h[8:16])[0]
            hdr = 16
        elif sz == 0:
            sz = self.n - off
        if sz < 8:
            return None
        return typ, sz, hdr

    def _moov(self):
        off = 0
        while off < self.n - 8:
            b = self._baslik(off)
            if not b:
                break
            typ, sz, hdr = b
            if typ == b"moov":
                self.f.seek(off + hdr)
                return self.f.read(sz - hdr)
            off += sz
        return b""

    def _oku(self, off, adet):
        """Toplu (pencere) okuma: her ornek icin ayri syscall olmasin."""
        if adet <= 0:
            return b""
        if self._win_bas <= off and off + adet <= self._win_bas + len(self._win):
            b = off - self._win_bas
            return self._win[b:b + adet]
        self.f.seek(off)
        veri = self.f.read(max(adet, 4 * 1048576))
        self._win_bas = off
        self._win = veri
        return veri[:adet]

    # ------------------------------------------------ iz bilgileri
    def kur(self, tur):
        """tur: b"vide" veya b"soun". Iz bilgilerini yukler."""
        moov = self._moov()
        if not moov:
            raise RuntimeError("MP4: moov kutusu yok")
        for t, b, s in _m4_boxlar(moov, 0, len(moov)):
            if t == b"mvex":
                for t2, b2, s2 in _m4_boxlar(moov, b, s):
                    if t2 == b"trex":
                        tid = struct.unpack_from(">I", moov, b2 + 4)[0]
                        self._trex[tid] = {
                            "sure": struct.unpack_from(">I", moov, b2 + 12)[0],
                            "boyut": struct.unpack_from(">I", moov, b2 + 16)[0],
                            "bayrak": struct.unpack_from(">I", moov, b2 + 20)[0],
                        }
            elif t == b"trak":
                iz = self._trak(moov, b, s)
                if iz and iz["tur"] == tur:
                    self.iz = iz
        if self.iz is None:
            raise RuntimeError("MP4: '%s' izi yok" % tur.decode("latin1"))
        self.parcali = bool(self._trex)
        return self.iz

    def _trak(self, moov, b, s):
        iz = {"tur": b"", "ts": 1, "id": 0, "entry": b"", "w": 0, "h": 0,
              "cocuk": {}, "stts": [], "ctts": [], "stsz": [], "stsz_sabit": 0,
              "stco": [], "stsc": [], "stss": set()}
        for t, cb, cs in _m4_boxlar(moov, b, s):
            if t == b"tkhd":
                ver = moov[cb]
                o = cb + 4 + (8 if ver == 0 else 16)
                iz["id"] = struct.unpack_from(">I", moov, o)[0]
            elif t == b"mdia":
                for t2, mb2, ms2 in _m4_boxlar(moov, cb, cs):
                    if t2 == b"mdhd":
                        ver = moov[mb2]
                        o = mb2 + 4 + (8 if ver == 0 else 16)
                        iz["ts"] = struct.unpack_from(">I", moov, o)[0] or 1
                    elif t2 == b"hdlr":
                        iz["tur"] = bytes(moov[mb2 + 8:mb2 + 12])
                    elif t2 == b"minf":
                        self._stbl(moov, mb2, ms2, iz)
        return iz

    def _stbl(self, moov, b, s, iz):
        # minf -> stbl (stsd/stts/... stbl'nin icindedir)
        for tb, b3, s3 in _m4_boxlar(moov, b, s):
            if tb == b"stbl":
                b, s = b3, s3
                break
        for tb, b3, s3 in _m4_boxlar(moov, b, s):
            if tb == b"stsd":
                o = b3 + 4
                cnt = struct.unpack_from(">I", moov, o)[0]
                o += 4
                if cnt:
                    esz = struct.unpack_from(">I", moov, o)[0]
                    ent = bytes(moov[o:o + esz])
                    govde = ent[8:]
                    et = bytes(ent[4:8])
                    iz["entry"] = et
                    if et in (b"avc1", b"avc3", b"hev1", b"hvc1"):
                        iz["w"] = struct.unpack_from(">H", govde, 24)[0]
                        iz["h"] = struct.unpack_from(">H", govde, 26)[0]
                        for ct, cbb, css in _m4_boxlar(govde, 78, len(govde)):
                            iz["cocuk"][ct] = bytes(govde[cbb:css])
                    else:
                        for ct, cbb, css in _m4_boxlar(govde, 28, len(govde)):
                            iz["cocuk"][ct] = bytes(govde[cbb:css])
            elif tb == b"stts":
                cnt = struct.unpack_from(">I", moov, b3 + 4)[0]
                p = b3 + 8
                for _ in range(cnt):
                    n2, d = struct.unpack_from(">II", moov, p)
                    iz["stts"].append((n2, d))
                    p += 8
            elif tb == b"ctts":
                ver = moov[b3]
                cnt = struct.unpack_from(">I", moov, b3 + 4)[0]
                p = b3 + 8
                for _ in range(cnt):
                    n2, of = struct.unpack_from(">Ii" if ver == 1 else ">II", moov, p)
                    iz["ctts"].append((n2, of))
                    p += 8
            elif tb == b"stsz":
                iz["stsz_sabit"] = struct.unpack_from(">I", moov, b3 + 4)[0]
                cnt = struct.unpack_from(">I", moov, b3 + 8)[0]
                if iz["stsz_sabit"] == 0:
                    p = b3 + 12
                    for _ in range(cnt):
                        iz["stsz"].append(struct.unpack_from(">I", moov, p)[0])
                        p += 4
                else:
                    iz["stsz"] = [iz["stsz_sabit"]] * cnt
            elif tb == b"stsc":
                cnt = struct.unpack_from(">I", moov, b3 + 4)[0]
                p = b3 + 8
                for _ in range(cnt):
                    iz["stsc"].append(struct.unpack_from(">III", moov, p))
                    p += 12
            elif tb == b"stco":
                cnt = struct.unpack_from(">I", moov, b3 + 4)[0]
                p = b3 + 8
                for _ in range(cnt):
                    iz["stco"].append(struct.unpack_from(">I", moov, p)[0])
                    p += 4
            elif tb == b"co64":
                cnt = struct.unpack_from(">I", moov, b3 + 4)[0]
                p = b3 + 8
                for _ in range(cnt):
                    iz["stco"].append(struct.unpack_from(">Q", moov, p)[0])
                    p += 8
            elif tb == b"stss":
                cnt = struct.unpack_from(">I", moov, b3 + 4)[0]
                p = b3 + 8
                for _ in range(cnt):
                    iz["stss"].add(struct.unpack_from(">I", moov, p)[0])
                    p += 4

    # ------------------------------------------------ ornekler
    def ornekler(self):
        if self.parcali:
            return self._parcali_ornekler()
        return self._duz_ornekler()

    def _parcali_ornekler(self):
        iz = self.iz
        tid = iz["id"]
        trex = self._trex.get(tid, {})
        dts = 0
        off = 0
        while off < self.n - 8:
            b = self._baslik(off)
            if not b:
                break
            typ, sz, hdr = b
            if typ != b"moof":
                off += sz
                continue
            self.f.seek(off + hdr)
            moof = self.f.read(sz - hdr)
            taban = off
            for t, mb, ms in _m4_boxlar(moof, 0, len(moof)):
                if t != b"traf":
                    continue
                fl = 0
                tf_tid = 0
                def_sure = def_boyut = def_bayrak = 0
                base_off = None
                tfdt = None
                trunlar = []
                for t2, b2, s2 in _m4_boxlar(moof, mb, ms):
                    if t2 == b"tfhd":
                        fl = struct.unpack_from(">I", moof, b2)[0] & 0xFFFFFF
                        tf_tid = struct.unpack_from(">I", moof, b2 + 4)[0]
                        p = b2 + 8
                        if fl & 0x1:
                            base_off = struct.unpack_from(">Q", moof, p)[0]
                            p += 8
                        if fl & 0x2:
                            p += 4
                        if fl & 0x8:
                            def_sure = struct.unpack_from(">I", moof, p)[0]
                            p += 4
                        if fl & 0x10:
                            def_boyut = struct.unpack_from(">I", moof, p)[0]
                            p += 4
                        if fl & 0x20:
                            def_bayrak = struct.unpack_from(">I", moof, p)[0]
                            p += 4
                    elif t2 == b"tfdt":
                        ver = moof[b2]
                        tfdt = (struct.unpack_from(">Q", moof, b2 + 4)[0]
                                if ver == 1 else
                                struct.unpack_from(">I", moof, b2 + 4)[0])
                    elif t2 == b"trun":
                        trunlar.append((b2, s2))
                if tf_tid != tid:
                    continue
                if tfdt is not None:
                    dts = tfdt
                if base_off is None:
                    base_off = taban
                if not def_sure:
                    def_sure = trex.get("sure", 0)
                if not def_boyut:
                    def_boyut = trex.get("boyut", 0)
                if not def_bayrak:
                    def_bayrak = trex.get("bayrak", 0)
                veri_off = base_off
                for tb2, ts2 in trunlar:
                    vf = struct.unpack_from(">I", moof, tb2)[0]
                    ver = vf >> 24
                    tfl = vf & 0xFFFFFF
                    cnt = struct.unpack_from(">I", moof, tb2 + 4)[0]
                    p = tb2 + 8
                    if tfl & 0x1:
                        doff = struct.unpack_from(">i", moof, p)[0]
                        p += 4
                        veri_off = base_off + doff
                    fsf = None
                    if tfl & 0x4:
                        fsf = struct.unpack_from(">I", moof, p)[0]
                        p += 4
                    for i in range(cnt):
                        sure = def_sure
                        boyut = def_boyut
                        bayrak = fsf if (fsf is not None and i == 0) else def_bayrak
                        co = 0
                        if tfl & 0x100:
                            sure = struct.unpack_from(">I", moof, p)[0]
                            p += 4
                        if tfl & 0x200:
                            boyut = struct.unpack_from(">I", moof, p)[0]
                            p += 4
                        if tfl & 0x400:
                            bayrak = struct.unpack_from(">I", moof, p)[0]
                            p += 4
                        if tfl & 0x800:
                            co = struct.unpack_from(
                                ">i" if ver == 1 else ">I", moof, p)[0]
                            p += 4
                        yield {"dts": dts, "co": co, "boyut": boyut,
                               "off": veri_off,
                               "anahtar": ((bayrak >> 16) & 1) == 0}
                        dts += sure
                        veri_off += boyut
            off += sz

    def _duz_ornekler(self):
        iz = self.iz
        stts = []
        for sayi, delta in iz["stts"]:
            stts.extend([delta] * sayi)
        ctts = []
        for sayi, of in iz["ctts"]:
            ctts.extend([of] * sayi)
        boyutlar = iz["stsz"]
        stsc = iz["stsc"]
        stss = iz["stss"]
        dts = 0
        ornek = 0
        for ci, c_off in enumerate(iz["stco"], start=1):
            # bu chunk'taki ornek sayisi (stsc)
            n = 0
            for ilk, adet, _ in stsc:
                if ilk <= ci:
                    n = adet
                else:
                    break
            o = c_off
            for _ in range(n):
                if ornek >= len(boyutlar):
                    return
                b = boyutlar[ornek]
                co = ctts[ornek] if ornek < len(ctts) else 0
                yield {"dts": dts, "co": co, "boyut": b, "off": o,
                       "anahtar": (ornek + 1) in stss or not stss}
                dts += stts[ornek] if ornek < len(stts) else 0
                o += b
                ornek += 1


class _M4VK:
    """Video izi -> `_mp4_yaz()` yazicisinin bekledigi arayuz."""

    def __init__(self, yol):
        self.ok = _M4Oku(yol)
        iz = self.ok.kur(b"vide")
        self.hevc = iz["entry"] in (b"hev1", b"hvc1")
        self.sps = iz["cocuk"].get(b"avcC") or iz["cocuk"].get(b"hvcC") or b""
        self.pps = self.sps
        self.vps = self.sps
        self.boyut = (iz["w"], iz["h"])
        self._avcc = iz["cocuk"].get(b"avcC") or b""
        self._hvcc = iz["cocuk"].get(b"hvcC") or b""
        self.ts = iz["ts"] or 1
        if not self.sps:
            raise RuntimeError("MP4: video parametre kumesi (avcC/hvcC) yok")

    def ornekler(self):
        ts = self.ts
        for s in self.ok.ornekler():
            d90 = (s["dts"] * 90000) // ts
            p90 = ((s["dts"] + s["co"]) * 90000) // ts
            veri = self.ok._oku(s["off"], s["boyut"])
            if len(veri) < s["boyut"]:
                veri = veri + b"\x00" * (s["boyut"] - len(veri))
            yield {"pts": p90, "dts": d90, "veri": veri,
                   "anahtar": s["anahtar"]}

    def avcc(self):
        return self._avcc

    def hvcc(self):
        return self._hvcc


class _M4AK:
    """Ses izi -> `_mp4_yaz()` yazicisinin bekledigi arayuz."""

    def __init__(self, yol):
        self.ok = _M4Oku(yol)
        iz = self.ok.kur(b"soun")
        self._asc = b""
        if b"esds" in iz["cocuk"]:
            self._asc = _m4_esds_asc(iz["cocuk"][b"esds"])
        self.sr, self.kanal, _ = _m4_asc_coz(self._asc)
        self.ts = iz["ts"] or self.sr
        if not self._asc:
            raise RuntimeError("MP4: ses yapilandirmasi (esds/ASC) yok")

    def ornekler(self):
        ts = self.ts
        for s in self.ok.ornekler():
            p90 = ((s["dts"] + s["co"]) * 90000) // ts
            veri = self.ok._oku(s["off"], s["boyut"])
            if len(veri) < s["boyut"]:
                veri = veri + b"\x00" * (s["boyut"] - len(veri))
            yield p90, veri

    def asc(self):
        return self._asc


def mp4_birlestir(video, ses, cikti, ilerleme=None, kapsam="", kirp=None):
    """video.mp4 + ses.m4a -> tek mp4 (ffmpeg'siz, MediaMuxer'siz)."""
    vk = _M4VK(video)
    ak = _M4AK(ses) if ses and os.path.isfile(ses) and \
        os.path.getsize(ses) > 0 else None
    toplam = 0
    try:
        toplam = os.path.getsize(video) + (os.path.getsize(ses) if ak else 0)
    except Exception:
        toplam = 0
    return _mp4_yaz(vk, ak, cikti, ilerleme=ilerleme, kapsam=kapsam,
                    toplam=toplam, kirp=kirp)


def ts_iki(video, ses, cikti):
    """Kotlin'den cagrilir: iki TS dosyasini tek, sesli TS'ye birlestirir."""
    try:
        f = ts_birlestir([(video, "video"), (ses, "ses")], cikti)
        return _j({"dosya": f,
                   "boyut_mb": round(os.path.getsize(f) / 1048576.0, 1)})
    except Exception as e:
        return _j({"hata": "%s: %s" % (type(e).__name__, str(e)[:300])})


def _altyazi_tasi(klasor, outdir, ad):
    """Gecici klasordeki altyazilari videonun yanina tasir.

    "... .tr.vtt" -> "<ad>.tr.vtt" (uzanti korunur; oynatici srt+vtt okur)
    """
    cikti = []
    try:
        os.makedirs(outdir, exist_ok=True)
    except Exception:
        pass
    try:
        for f in sorted(os.listdir(klasor)):
            if not f.lower().endswith((".srt", ".vtt")):
                continue
            eski = os.path.join(klasor, f)
            if not os.path.isfile(eski):
                continue
            parca = f.rsplit(".", 2)
            dil = parca[1] if len(parca) >= 3 else ""
            uzanti = os.path.splitext(f)[1].lower()
            yeni_ad = ad + (("." + dil) if dil and len(dil) <= 8 else "") + uzanti
            yeni = os.path.join(outdir, yeni_ad)
            try:
                if os.path.abspath(eski) != os.path.abspath(yeni):
                    if os.path.isfile(yeni):
                        os.remove(yeni)
                    os.replace(eski, yeni)
                cikti.append(yeni)
            except Exception:
                pass
    except Exception:
        pass
    return cikti


def _m4_dosya_mi(yol):
    """ISO-BMFF (mp4/m4a/mov) mi? Ilk kutu ftyp/moov/moof/free ise evet."""
    try:
        with open(yol, "rb") as f:
            h = f.read(12)
        if len(h) < 8:
            return False
        return h[4:8] in (b"ftyp", b"moov", b"moof", b"free", b"styp", b"skip")
    except Exception:
        return False


def _tek_dosya(klasor, onek):
    """`onek.ext` bicimindeki indirilmis dosyayi bulur."""
    try:
        for f in sorted(os.listdir(klasor)):
            if not f.startswith(onek + "."):
                continue
            if f.endswith((".part", ".ytdl", ".srt", ".vtt", ".json3", ".jpg",
                           ".webp", ".png", ".temp")):
                continue
            p = os.path.join(klasor, f)
            if os.path.isfile(p) and os.path.getsize(p) > 0:
                return p
    except Exception:
        pass
    return ""


def _indir_parcali(yt_dlp, url, hj, klasor, cb, yh, hz, kesit,
                   alt_dil="", alt_oto=0, uydu=0):
    """ffmpeg YOKKEN videoyu ve sesi AYRI indirir.

    Amac: yt-dlp'nin "merging of multiple formats but ffmpeg is not
    installed" hatasini tamamen ortadan kaldirmak. Iki parca iner, birlestirmeyi
    Android'in kendi MediaMuxer'i yapar (Kotlin: Birlestir.kt). Yeniden kodlama
    yok, kalite kaybi yok.

    6.19:
      - YouTube bazi videolarda yalniz DASH (video-only + audio-only) format
        sunar; "tek dosyada ses" (best) hic yoktur. Eski kod bu durumda
        "Requested format is not available" hatasi veriyordu. Artik parcali
        seciciler kademeli denenir (once avc1/mp4, sonra herhangi bir kodek,
        sonra tek dosya) ve hata mesaji GERCEK sebebi soyler.
      - YouTube ara sira 403 veriyor (gecici). Her parca 3 kez denenir
        (taze extract_info ile; URL'ler yenilenir).
      - Ses secicisi yanlislikla sesi de gomulu TEK dosyayi secmisse (b)
        onunla birlestirme yapilmaz: o dosya zaten tamdir.
    """
    # 6.20: "Eski cihaz uyumu" (uydu alicisi / TV): H.264 Main profil,
    # en cok 30 fps, en cok 1080p. YouTube 1080p60 High profil (avc1.6400xx)
    # ve 60 fps akis eski alicilarda ACILMIYOR.
    hh = int(yh or 0)
    if int(uydu or 0) == 1:
        if hh <= 0 or hh > 1080:
            hh = 1080
        vsecs = [
            ("bv*[height<=%d][fps<=30][vcodec^=avc1.4d][ext=mp4]/"
             "bv*[height<=%d][fps<=30][vcodec^=avc1][ext=mp4]/"
             "bv*[height<=%d][fps<=30][ext=mp4]/"
             "bv*[height<=%d][fps<=30]" % (hh, hh, hh, hh)),
            ("bv*[height<=%d][vcodec^=avc1.4d][ext=mp4]/"
             "bv*[height<=%d][vcodec^=avc1][ext=mp4]/"
             "bv*[height<=%d][ext=mp4]" % (hh, hh, hh)),
            "bv*[height<=%d]/bv*/b[height<=%d]/b" % (hh, hh),
        ]
        asecs = ["ba[acodec^=mp4a][ext=m4a]/ba[acodec^=mp4a]/ba",
                 "ba/b"]
    elif hh:
        vsecs = [
            ("bv*[height<=%d][vcodec^=avc1][ext=mp4]/"
             "bv*[height<=%d][vcodec^=avc1]/"
             "bv*[height<=%d][ext=mp4]/bv*[height<=%d]" % (hh, hh, hh, hh)),
            "bv*[height<=%d]/bv*/b[height<=%d]/b" % (hh, hh),
        ]
    else:
        vsecs = ["bv*[vcodec^=avc1][ext=mp4]/bv*",
                 "bv*/b"]
    asecs = ["ba[acodec^=mp4a][ext=m4a]/ba[acodec^=mp4a]/ba",
             "ba/b"]

    def tek(secs, onek, etiket, alt=False):
        sonhata = ""
        for deneme in range(3):
            for sec in secs:
                o = _ydl_opts(klasor, hj, cb=cb, ffmpeg_bin="", yukseklik=0,
                              mod="mp4", hiz=hz, kesit=kesit, altyazi=alt,
                              alt_dil=alt_dil, alt_oto=alt_oto)
                o["format"] = sec
                o["outtmpl"] = {"default": os.path.join(klasor, onek + ".%(ext)s")}
                info = None
                try:
                    with yt_dlp.YoutubeDL(o) as y:
                        info = y.extract_info(url, download=True)
                except Exception as e:
                    sonhata = "%s: %s" % (type(e).__name__, str(e)[:240])
                    if "Requested format is not available" in sonhata:
                        continue              # secici uymadi: sonrakini dene
                    break                     # ag hatasi: tekrar dene
                p = _tek_dosya(klasor, onek)
                if p:
                    return p, (info or {})
            if deneme < 2:
                time.sleep(1.5 * (deneme + 1))
        raise RuntimeError("%s parcasi indirilemedi: %s" %
                           (etiket, sonhata or "bilinmeyen hata"))

    cb.onProgress(1.0, 0.0, 0.0, 0.0, 0, "Video indiriliyor")
    v, vi = tek(vsecs, "v", "Video", alt=bool(alt_dil))
    if not v:
        raise RuntimeError("video parcasi indirilemedi")
    cb.onProgress(50.0, 0.0, 0.0, 0.0, 0, "Ses indiriliyor")
    a, ai = tek(asecs, "a", "Ses")
    # "Ses" secicisi tek dosyada sesi gomulu formati sectiyse: tekrar indirme
    try:
        rq = (ai.get("requested_downloads") or [{}])[0]
        if a and rq.get("vcodec") not in (None, "none"):
            a = ""                       # video zaten sesli: birlestirme gerekmez
    except Exception:
        pass
    cb.onProgress(90.0, 0.0, 0.0, 0.0, 0, "Birlestiriliyor")
    return v, a


def download(job_json, outdir, ffmpeg_bin="", progress=None):
    try:
        j = json.loads(job_json)
    except Exception as e:
        return _j({"hata": "job: %s" % e})
    ad = _temiz(j.get("ad") or "video")
    hj = j.get("headers") or "{}"
    h = _hdr(hj)
    try:
        parca = int(j.get("parca") or 0)
    except Exception:
        parca = 0
    os.makedirs(outdir, exist_ok=True)

    class CB:
        def onProgress(self, *a):
            try:
                if progress is not None:
                    progress.onProgress(*a)
            except Exception:
                pass

    cb = CB()
    # 6.16: bu indirmenin kapsami (URL). Kart uzerindeki Durdur yalnizca bu
    # URL'yi hedefler; baska indirmeler etkilenmez.
    cb.kapsam = j.get("url") or ""
    iptal_temizle()
    iptal_url_temizle(cb.kapsam)
    _klasor_hatirla(cb.kapsam, "", j.get("bas") or 0, j.get("son") or 0)
    devam = (j.get("devam") or "").strip()
    devam_var = bool(devam) and os.path.isdir(devam)
    klasor = ""
    try:
        mod = (j.get("mod") or "mp4").lower()
        uzanti = {"mkv": ".mkv", "m4a": ".m4a", "mp3": ".mp3"}.get(mod, ".mp4")
        kesit = {"bas": float(j.get("bas") or 0), "son": float(j.get("son") or 0)}
        alt_yol = j.get("altyazi") or ""

        if j.get("kind") == "resim":
            # 6.25: dogrudan fotograf (Instagram/TikTok/Facebook). ffmpeg yok,
            # yt-dlp yok; basit HTTP indirme + Icerik-Tipi'ndan uzanti.
            cb.onProgress(5.0, 0.0, 0.0, 0.0, 0, "Fotograf indiriliyor")
            r = gorsel_indir(j["url"], hj, outdir, ad)
            cb.onProgress(100.0, r.get("boyut_mb", 0.0), 0.0, 0.0, 0, "Tamam")
            return _j(r)

        if j.get("kind") == "dosya":
            sure = float(j.get("sure") or 0)
            cikti = os.path.join(outdir, ad + uzanti)
            if _ff_calisir(ffmpeg_bin):
                _ffmpeg_hls(j["url"], None, h, ffmpeg_bin, cikti, cb, sure, mod,
                            kesit["bas"], kesit["son"], alt_yol,
                            int(j.get("hiz") or 0))
            else:
                # ffmpeg yok: Range ile indir (yarida kalirsa devam eder)
                _indir_dosya(j["url"], h, cikti, cb, int(j.get("hiz") or 0))
                # 6.21: baslangic/bitis verildiyse kendi muxer'imizle kirp
                if (kesit["bas"] > 0 or kesit["son"] > 0) and _m4_dosya_mi(cikti):
                    try:
                        cb.onProgress(96.0, 0.0, 0.0, 0.0, 0, "Kesit kirpiliyor")
                        gec = cikti + ".kirp.mp4"
                        mp4_birlestir(cikti, "", gec, kapsam=cb.kapsam,
                                      kirp={"bas": kesit["bas"],
                                            "son": kesit["son"]})
                        if os.path.isfile(gec) and os.path.getsize(gec) > 0:
                            try:
                                os.remove(cikti)
                            except Exception:
                                pass
                            os.replace(gec, cikti)
                    except Exception as e_k:
                        try:
                            if os.path.isfile(cikti + ".kirp.mp4"):
                                os.remove(cikti + ".kirp.mp4")
                        except Exception:
                            pass
                        if "IPTAL" in str(e_k):
                            raise
            cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
            return _j({"dosya": cikti, "boyut_mb":
                       round(os.path.getsize(cikti) / 1048576.0, 1)})

        if j.get("kind") == "hls":
            sure = float(j.get("sure") or 0)
            cikti = os.path.join(outdir, ad + uzanti)
            hz_j = int(j.get("hiz") or 0)
            # DIKKAT: dosya var diye ffmpeg "calisiyor" sayilmaz. Calismayan
            # ikiliyle yola cikmak, koca filmi indirip BIRLESTIRME asamasinda
            # kaybetmeye ve her denemede bastan indirmeye yol aciyordu.
            ff_ok = _ff_calisir(ffmpeg_bin)
            ses_var = bool(j.get("audio"))
            ses_modu = mod in ("m4a", "mp3")

            # --- strateji secimi -------------------------------------------
            # Sifreli (AES-128) akis: tek yol ffmpeg.
            # Sifresiz akis: PARCA YOLU — cunku kaldigi yerden devam eder ve
            # ffmpeg calismasa da MediaMuxer ile birlestirilebilir.
            sifreli = False
            if ff_ok:
                try:
                    raw0, fin0 = _get(j["url"], h, limit=3000000, timeout=30)
                    dm = parse_m3u8(raw0.decode("utf-8", "ignore"), fin0)
                    if dm["master"] and dm["variants"]:
                        vu = sorted(dm["variants"], key=lambda x: -(x["h"] or 0))[0]["url"]
                        raw1, fin1 = _get(vu, h, limit=3000000, timeout=30)
                        dm = parse_m3u8(raw1.decode("utf-8", "ignore"), fin1)
                    sifreli = bool(dm.get("aes") or dm.get("drm"))
                except Exception:
                    sifreli = False

            if devam_var:
                klasor = devam
                hazir_mb = round(_klasor_bayt(klasor) / 1048576.0, 1)
                cb.onProgress(0.0, hazir_mb, 0.0, 0.0, 0,
                              "Devam: %.1f MB hazir" % hazir_mb)
            else:
                klasor = tempfile.mkdtemp(prefix=".tmp_", dir=outdir)
            _klasor_hatirla(cb.kapsam, klasor, j.get("bas") or 0, j.get("son") or 0)

            # 1) Yalnizca sifreli akista ya da sadece-ses isteginde ffmpeg
            if ff_ok and (sifreli or ses_modu):
                try:
                    cb.onProgress(1.0, 0.0, 0.0, 0.0, 0, "Indiriliyor (sifreli)")
                    _ffmpeg_hls(j["url"], j.get("audio") or None, h,
                                ffmpeg_bin, cikti, cb, sure, mod,
                                kesit["bas"], kesit["son"], alt_yol, hz_j)
                    cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                    return _j({"dosya": cikti, "boyut_mb":
                               round(os.path.getsize(cikti) / 1048576.0, 1)})
                except Exception as e:
                    if "IPTAL" in str(e):
                        raise
                    if os.path.isfile(cikti):
                        try:
                            os.remove(cikti)
                        except Exception:
                            pass
                    raise RuntimeError(
                        "Sifreli akis ffmpeg ile indirilemedi: %s" % str(e)[:300])

            if ses_modu:
                # Sadece ses: ayri ses akisi varsa onu indir, MediaMuxer ile
                # m4a'ya paketle (ffmpeg gerekmez). Yoksa videodan ayiklama
                # yapilamaz — net hata ver.
                ses_url = (j.get("audio") or "").strip() or (
                    j["url"] if j.get("ses_only") else "")
                if not ses_url:
                    raise RuntimeError(
                        "Sadece ses icin ayri ses akisi yok ve ffmpeg "
                        "calismiyor. MP4 olarak indir.")
                try:
                    cb.onProgress(1.0, 0.0, 0.0, 0.0, 0, "Ses indiriliyor")
                    a2 = _indir_pl(ses_url, h, klasor, "a", cb, 0.0, 1.0,
                                   "Ses", hz_j, isci=parca)
                except Exception as e_a:
                    if "IPTAL" in str(e_a):
                        raise
                    raise RuntimeError(
                        "Ses akisi indirilemedi: %s" % str(e_a)[:200])
                cb.onProgress(96.0, 0.0, 0.0, 0.0, 0, "Ses paketleniyor")
                return _j({"parcalar": ["", a2], "ses_birlestir": 1,
                           "boyut_mb": round(os.path.getsize(a2) / 1048576.0, 1)})

            # 2) Parca yolu (sifresiz) — kaldigi yerden devam eder
            vbilgi = {}
            abilgi = {}
            try:
                v = _indir_pl(j["url"], h, klasor, "v", cb, 0.0,
                              0.5 if ses_var else 1.0, "Video", hz_j,
                              kesit=kesit, bilgi=vbilgi, isci=parca)
                a = _indir_pl(j["audio"], h, klasor, "a", cb, 50.0, 0.45,
                              "Ses", hz_j, kesit=kesit,
                              bilgi=abilgi, isci=parca) if ses_var else None
            except Exception as e_seg:
                if "IPTAL" in str(e_seg):
                    raise
                # Erken hata + sifreli olabilir: ffmpeg son bir sans (ancak
                # neredeyse hic veri inmemediyse; yoksa bastan indirmeyiz).
                if ff_ok and _klasor_bayt(klasor) < 5 * 1048576:
                    try:
                        _sil_klasor(klasor)
                        cb.onProgress(1.0, 0.0, 0.0, 0.0, 0, "ffmpeg deneniyor")
                        _ffmpeg_hls(j["url"], j.get("audio") or None, h,
                                    ffmpeg_bin, cikti, cb, sure, mod,
                                    kesit["bas"], kesit["son"], alt_yol, hz_j)
                        cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                        return _j({"dosya": cikti, "boyut_mb":
                                   round(os.path.getsize(cikti) / 1048576.0, 1)})
                    except Exception:
                        pass
                raise

            # 6.21: kesit kirpma degerleri (kayma = ilk indirilen parcanin
            # film basindan uzakligi; parcalar zaten araliktan secildi).
            kirp = None
            if kesit["bas"] > 0 or kesit["son"] > 0:
                ofs = float(vbilgi.get("kayma") or 0.0)
                rb = max(0.0, kesit["bas"] - ofs)
                rs = (kesit["son"] - ofs) if kesit["son"] > 0 else 0.0
                if rs > 0 and rs <= rb:
                    rs = 0.0
                if rb > 0 or rs > 0:
                    kirp = {"bas": rb, "son": rs}

            cb.onProgress(96.0, 0.0, 0.0, 0.0, 0, "Birlestiriliyor")

            # ffmpeg yok: birlestirme Python'da (6.14: dogrudan MP4)
            if not ff_ok:
                if a:
                    # 1) TERCiH: saf Python TS->MP4. ffmpeg ve MediaMuxer
                    #    kullanilmaz; cikti her oynaticida acilir.
                    mp4_hata = ""
                    ts_hata = ""
                    ts_mi = v.lower().endswith((".ts", ".m4s")) or \
                        os.path.splitext(v)[1].lower() in (".ts", ".m4s")
                    if ts_mi and not v.lower().endswith(".m4s"):
                        try:
                            cb.onProgress(96.0, 0.0, 0.0, 0.0, 0,
                                          "MP4'e ceviriyor")
                            hedef_mp4 = os.path.join(outdir, ad + ".mp4")

                            def _mp4_il(bayt, top):
                                try:
                                    if top > 0:
                                        cb.onProgress(96.0 + 3.5 * bayt / top,
                                                      bayt / 1048576.0, 0.0,
                                                      0.0, 0, "MP4'e ceviriyor")
                                except Exception:
                                    pass

                            ts_mp4(v, a, hedef_mp4, ilerleme=_mp4_il,
                                   kapsam=cb.kapsam, kirp=kirp)
                            _sil_klasor(klasor)
                            cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                            return _j({
                                "dosya": hedef_mp4,
                                "boyut_mb": round(
                                    os.path.getsize(hedef_mp4) / 1048576.0, 1)})
                        except Exception as e_mp4:
                            try:
                                pm = os.path.join(outdir, ad + ".mp4")
                                if os.path.isfile(pm):
                                    os.remove(pm)
                            except Exception:
                                pass
                            # 6.17: Durdur/iptal istegi birleştirmeyi kesti:
                            # yarim mp4 atildi, parcalar diskte -> devam eder.
                            if "IPTAL" in str(e_mp4):
                                raise
                            # 6.18: sebep kaybolmasin (Kotlin kayda yazar)
                            mp4_hata = "%s: %s" % (type(e_mp4).__name__,
                                                   str(e_mp4)[:220])
                            try:
                                cb.onProgress(96.0, 0.0, 0.0, 0.0, 0,
                                              "TS'e birlestiriliyor")
                            except Exception:
                                pass
                        # 2) olmazsa iki TS'yi birlestir (eski yol)
                        try:
                            hedef_ts = os.path.join(outdir, ad + ".ts")
                            ts_birlestir([(v, "video"), (a, "ses")], hedef_ts)
                            _sil_klasor(klasor)
                            cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                            return _j({
                                "dosya": hedef_ts, "mp4_dene": 1,
                                "mp4_hata": mp4_hata,
                                "boyut_mb": round(
                                    os.path.getsize(hedef_ts) / 1048576.0, 1)})
                        except Exception as e_ts:
                            ts_hata = "%s: %s" % (type(e_ts).__name__,
                                                  str(e_ts)[:180])
                            # olmazsa eski yol (Kotlin MediaMuxer)
                            try:
                                if os.path.isfile(os.path.join(outdir, ad + ".ts")):
                                    os.remove(os.path.join(outdir, ad + ".ts"))
                            except Exception:
                                pass
                            cb.onProgress(96.0, 0.0, 0.0, 0.0, 0,
                                          "MediaMuxer'a devrediliyor")
                    # 6.18: `devam` ARTIK BURADA DA DONER. Parcalar tek
                    # dosyaya birlestirildigi icin `.part` kalmamisti; eski
                    # kod "devam yok" diyor, tekrar deneme TUM videoyu
                    # SIFIRDAN indiriyordu.
                    return _j({"parcalar": [v, a], "birlestir": 1,
                               "mp4_hata": mp4_hata, "ts_hata": ts_hata,
                               "devam": klasor if _devam_var_mi(klasor) else "",
                               "boyut_mb": round((os.path.getsize(v) +
                                                  os.path.getsize(a)) / 1048576.0, 1)})
                # Tek dosya: fMP4 ise zaten MP4'tur; TS ise MP4'e cevir
                mp4_hata = ""
                if v.lower().endswith(".m4s") and kirp:
                    # 6.21: fMP4 tek dosya + kesit: kendi muxer'imizle kirp
                    try:
                        cb.onProgress(96.0, 0.0, 0.0, 0.0, 0,
                                      "MP4'e ceviriyor")
                        hedef_mp4 = os.path.join(outdir, ad + ".mp4")
                        mp4_birlestir(v, "", hedef_mp4, kapsam=cb.kapsam,
                                      kirp=kirp)
                        _sil_klasor(klasor)
                        cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                        return _j({"dosya": hedef_mp4,
                                   "boyut_mb": round(
                                       os.path.getsize(hedef_mp4) / 1048576.0, 1)})
                    except Exception as e_k2:
                        if "IPTAL" in str(e_k2):
                            raise
                        try:
                            if os.path.isfile(os.path.join(outdir, ad + ".mp4")):
                                os.remove(os.path.join(outdir, ad + ".mp4"))
                        except Exception:
                            pass
                        mp4_hata = "%s: %s" % (type(e_k2).__name__,
                                               str(e_k2)[:200])
                        yeni_uz = ".mp4"
                elif v.lower().endswith(".m4s"):
                    yeni_uz = ".mp4"
                else:
                    try:
                        cb.onProgress(96.0, 0.0, 0.0, 0.0, 0,
                                      "MP4'e ceviriyor")
                        hedef_mp4 = os.path.join(outdir, ad + ".mp4")

                        def _mp4_il2(bayt, top):
                            try:
                                if top > 0:
                                    cb.onProgress(96.0 + 3.5 * bayt / top,
                                                  bayt / 1048576.0, 0.0, 0.0, 0,
                                                  "MP4'e ceviriyor")
                            except Exception:
                                pass

                        ts_mp4(v, "", hedef_mp4, ilerleme=_mp4_il2,
                               kapsam=cb.kapsam, kirp=kirp)
                        _sil_klasor(klasor)
                        cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                        return _j({
                            "dosya": hedef_mp4,
                            "boyut_mb": round(
                                os.path.getsize(hedef_mp4) / 1048576.0, 1)})
                    except Exception as e_mp4b:
                        try:
                            pm = os.path.join(outdir, ad + ".mp4")
                            if os.path.isfile(pm):
                                os.remove(pm)
                        except Exception:
                            pass
                        # 6.17: Durdur birleştirmeyi kestiyse .ts yoluna
                        # DUSME: parcalar diskte kalsin ve devam edebilsin.
                        if "IPTAL" in str(e_mp4b):
                            raise
                        mp4_hata = "%s: %s" % (type(e_mp4b).__name__,
                                               str(e_mp4b)[:220])
                    yeni_uz = ".ts"
                cikti = os.path.join(outdir, ad + yeni_uz)
                if os.path.isfile(cikti):
                    os.remove(cikti)
                os.replace(v, cikti)
                _sil_klasor(klasor)
                cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                return _j({"dosya": cikti,
                           "mp4_dene": 1 if yeni_uz == ".ts" else 0,
                           "mp4_hata": mp4_hata,
                           "boyut_mb":
                           round(os.path.getsize(cikti) / 1048576.0, 1)})

            # ffmpeg var: tekrar kodlamadan birlestir
            cikti = os.path.join(outdir, ad + ".mp4")
            cmd = [ffmpeg_bin, "-hide_banner", "-nostdin", "-y",
                   "-loglevel", "error", "-i", v]
            if a:
                cmd += ["-i", a]
            cmd += ["-map", "0:v:0"]
            cmd += (["-map", "1:a:0?"] if a else ["-map", "0:a:0?"])
            cmd += ["-c", "copy", "-movflags", "+faststart", cikti]
            r = subprocess.run(cmd, capture_output=True, text=True, timeout=7200)
            if r.returncode != 0 or not os.path.isfile(cikti):
                # ffmpeg birlestiremedi: MediaMuxer'a sans ver (veri kaybi yok)
                try:
                    if os.path.isfile(cikti):
                        os.remove(cikti)
                except Exception:
                    pass
                if a:
                    return _j({"parcalar": [v, a], "birlestir": 1,
                               "boyut_mb": round((os.path.getsize(v) +
                                                  os.path.getsize(a)) / 1048576.0, 1)})
                raise RuntimeError("ffmpeg birlestirme: " + (r.stderr or "")[-300:])
            for p in (v, a):
                try:
                    if p and os.path.isfile(p):
                        os.remove(p)
                except Exception:
                    pass
            _sil_klasor(klasor)
            cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
            return _j({"dosya": cikti, "boyut_mb":
                       round(os.path.getsize(cikti) / 1048576.0, 1)})

        yt_dlp = _yt()
        yh = int(j.get("yukseklik") or 0)
        hz = int(j.get("hiz") or 0)
        # 6.42: ayni akistan es zamanli parca sayisi (Ayarlar; 0 = varsayilan 8)
        try:
            parca = int(j.get("parca") or 0)
        except Exception:
            parca = 0
        alt_dil = (j.get("altyazi_dil") or "").strip()
        alt_oto = int(j.get("altyazi_oto") or 0)
        mod_j = (j.get("mod") or "mp4").lower()
        alt_iste = (int(j.get("altyazi_dosya") or 0) == 1) and bool(alt_dil or True)
        # ffmpeg gercekten calisiyor mu? (dosya olmasi yetmez)
        ff_ok = _ff_calisir(ffmpeg_bin)
        # Her is KENDI gecici klasorune indirir. Klasor adi URL+kalite+mod'dan
        # turetilir: ayni is yeniden denenirse yt-dlp .part dosyalarini bulur ve
        # BASTAN indirmez (film/dizi sitelerinde "tekrar tekrar iniyor" sikayeti).
        _h = hashlib.md5(((j.get("url") or "") + "|" + str(yh) + "|" +
                          mod_j + "|%d-%d" % (int(kesit["bas"]),
                                              int(kesit["son"]))
                          ).encode("utf-8")).hexdigest()[:12]
        yt_klasor = os.path.join(outdir, ".yt_" + _h)
        os.makedirs(yt_klasor, exist_ok=True)

        # ffmpeg calismiyorsa birlestirme YAPILAMAZ: iki parcayi ayri indirip
        # MediaMuxer'a birak. Boylece "ffmpeg is not installed" hatasi olusmaz.
        if not ff_ok and mod_j in ("mp4", "mkv") and \
                int(j.get("liste") or 0) != 1:
            try:
                # 6.21: yt-dlp'nin `download_ranges` ozelligi ffmpeg ister;
                # ffmpeg calismadigi icin kesit ORADA uygulanamaz. O yuzden
                # tamami indirilir, kesit kendi muxer'imizde kirpilir.
                v, a = _indir_parcali(yt_dlp, j["url"], hj, yt_klasor, cb,
                                      yh, hz, None, alt_dil, alt_oto,
                                      int(j.get("uydu") or 0))
                alt_yollar = _altyazi_tasi(yt_klasor, outdir, ad)
                kirp_yt = None
                if kesit["bas"] > 0 or kesit["son"] > 0:
                    kirp_yt = {"bas": kesit["bas"], "son": kesit["son"]}
                if not a:
                    # sitede tek dosyada ses vardi: birlestirmeye gerek yok
                    hedef0 = os.path.join(outdir, ad + os.path.splitext(v)[1])
                    if os.path.isfile(hedef0):
                        os.remove(hedef0)
                    if kirp_yt and _m4_dosya_mi(v):
                        # 6.21: kesit -> kendi muxer'imizle kirp
                        hedef0 = os.path.join(outdir, ad + ".mp4")
                        mp4_birlestir(v, "", hedef0, kapsam=cb.kapsam,
                                      kirp=kirp_yt)
                    else:
                        os.replace(v, hedef0)
                    _sil_klasor(yt_klasor)
                    cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                    return _j({"dosya": hedef0,
                               "altyazi": (alt_yollar[0] if alt_yollar else ""),
                               "altyazilar": alt_yollar,
                               "boyut_mb": round(
                                   os.path.getsize(hedef0) / 1048576.0, 1)})
                # 6.20: video + ses PARCALARINI biz birlestiriyoruz (MP4 -> MP4).
                # Eskiden Android'in MediaMuxer'i yapiyordu; o, ornek
                # zamanlarinin ARTAN olmasini zorunlu tuttugu icin B-kareli
                # akista karelerin ~%45'ini eliyor ve bozuk/oynatilamayan mp4
                # uretiyordu (eski uydu alicilari acmiyordu). Simdi cikti
                # ts_mp4 ile ayni yazicidan cikiyor: DTS/PTS dogru.
                e_m4 = None
                if _m4_dosya_mi(v) and _m4_dosya_mi(a):
                    try:
                        cb.onProgress(96.0, 0.0, 0.0, 0.0, 0, "MP4'e ceviriyor")
                        hedef_mp4 = os.path.join(outdir, ad + ".mp4")

                        def _m4_il(bayt, top):
                            try:
                                if top > 0:
                                    cb.onProgress(96.0 + 3.5 * bayt / top,
                                                  bayt / 1048576.0, 0.0, 0.0, 0,
                                                  "MP4'e ceviriyor")
                            except Exception:
                                pass

                        mp4_birlestir(v, a, hedef_mp4, ilerleme=_m4_il,
                                      kapsam=cb.kapsam, kirp=kirp_yt)
                        _sil_klasor(yt_klasor)
                        cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                        return _j({"dosya": hedef_mp4,
                                   "altyazi": (alt_yollar[0] if alt_yollar else ""),
                                   "altyazilar": alt_yollar,
                                   "boyut_mb": round(
                                       os.path.getsize(hedef_mp4) / 1048576.0, 1)})
                    except Exception as e_m4:
                        try:
                            if os.path.isfile(hedef_mp4):
                                os.remove(hedef_mp4)
                        except Exception:
                            pass
                        if "IPTAL" in str(e_m4):
                            raise
                        try:
                            cb.onProgress(96.0, 0.0, 0.0, 0.0, 0,
                                          "Birlestiriliyor (yedek)")
                        except Exception:
                            pass
                return _j({"parcalar": [v, a], "birlestir": 1,
                           "m4_hata": (str(e_m4)[:200] if e_m4 else ""),
                           "altyazi": (alt_yollar[0] if alt_yollar else ""),
                           "altyazilar": alt_yollar,
                           "boyut_mb": round((os.path.getsize(v) +
                                              os.path.getsize(a)) / 1048576.0, 1)})
            except Exception as e_p:
                # 6.19: Parcali yol denendi ve BASARISIZ. Eskiden burada
                # birlesmesiz "best[...]" secicisine dusuluyordu; YouTube'un
                # yalniz DASH sunan videolarinda o secici her zaman
                # "Requested format is not available" diyor ve GERCEK sebebi
                # (403, ag, kodek...) gizliyordu. Artik gercek hata bildirilir.
                if "IPTAL" in str(e_p):
                    raise
                try:
                    cb.onProgress(1.0, 0.0, 0.0, 0.0, 0, "Tek dosya deneniyor")
                except Exception:
                    pass
                raise RuntimeError(str(e_p)[:700])

        try:
            info = None
            with yt_dlp.YoutubeDL(
                    _ydl_opts(yt_klasor, hj, cb=cb, ffmpeg_bin=ffmpeg_bin,
                              yukseklik=yh, mod=(j.get("mod") or "mp4"),
                              hiz=hz, kesit=kesit,
                              liste=(int(j.get("liste") or 0) == 1),
                              altyazi=(int(j.get("altyazi_dosya") or 0) == 1),
                              alt_dil=alt_dil, alt_oto=alt_oto)) as y:
                info = y.extract_info(j["url"], download=True)
        except Exception as e_yt:
            # Guvenlik agi: ffmpeg testi yanlis olsa bile kullaniciya
            # "indirilemedi" diye donmesin — birlesmesiz tek formati dene.
            if "ffmpeg is not installed" in str(e_yt) or \
                    "merging of multiple formats" in str(e_yt):
                try:
                    # 6.21: ffmpeg_bin="" -> download_ranges CALISMAZ
                    # (ffmpeg gerekir). Kesit bu yolda uygulanmaz.
                    o2 = _ydl_opts(yt_klasor, hj, cb=cb, ffmpeg_bin="",
                                   yukseklik=yh, mod="mp4", hiz=hz, kesit=None,
                                   altyazi=False)
                    o2["format"] = ("b[height<=%d][ext=mp4]/b[height<=%d]/b"
                                    % (yh, yh)) if yh else "b[ext=mp4]/b"
                    with yt_dlp.YoutubeDL(o2) as y2:
                        info = y2.extract_info(j["url"], download=True)
                    cb.onProgress(96.0, 0.0, 0.0, 0.0, 0, "Tek dosya (birlestirmesiz)")
                except Exception:
                    info = None
            if info is None:
                # Takip/toplu islerinde sayfa yt-dlp'ye taninmiyor olabilir:
                # sayfadaki akisi bul ve dogrudan indir.
                if int(j.get("sayfa_tara") or 0) == 1 and \
                        ffmpeg_bin and _ff_calisir(ffmpeg_bin):
                    cb.onProgress(1.0, 0.0, 0.0, 0.0, 0, "Sayfada akis araniyor")
                    tara = json.loads(sayfa_tara(j["url"], hj, yt_klasor))
                    adresler = [u for u in (tara.get("adresler") or [])
                                if ".m3u8" in u.lower() or ".mpd" in u.lower()]
                    son_hata = None
                    bas_t = time.time()
                    for u2 in adresler[:6]:
                        try:
                            cikti2 = os.path.join(outdir, ad + uzanti)
                            _ffmpeg_hls(u2, None, h, ffmpeg_bin, cikti2, cb, 0.0,
                                        mod, kesit["bas"], kesit["son"], alt_yol, hz)
                            cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                            return _j({"dosya": cikti2, "boyut_mb":
                                       round(os.path.getsize(cikti2) / 1048576.0, 1)})
                        except Exception as e2:
                            son_hata = e2
                            try:
                                if os.path.isfile(cikti2):
                                    os.remove(cikti2)
                            except Exception:
                                pass
                            # Bir aday gercekten indirmeye basladi ve uzun surdu:
                            # digerlerini denemek bastan indirmek olur.
                            if time.time() - bas_t > 90:
                                break
                            continue
                    if son_hata is not None:
                        raise son_hata
                raise e_yt
        # Playlist: tum girdiler indirildiyse hepsini bildir (sessiz kayip olmasin)
        if info.get("_type") == "playlist" and int(j.get("liste") or 0) == 1:
            dosyalar = []
            for e in (info.get("entries") or []):
                if not e:
                    continue
                for rd0 in (e.get("requested_downloads") or []):
                    y0 = rd0.get("filepath")
                    if y0 and os.path.isfile(y0):
                        dosyalar.append(y0)
            if dosyalar:
                # gecici klasorden disari tasi
                tasinan = []
                for i0, y0 in enumerate(dosyalar):
                    hedef0 = os.path.join(
                        outdir,
                        (ad if len(dosyalar) == 1 else "%s-%03d" % (ad, i0 + 1))
                        + os.path.splitext(y0)[1])
                    try:
                        if os.path.isfile(hedef0):
                            os.remove(hedef0)
                        os.replace(y0, hedef0)
                        tasinan.append(hedef0)
                    except Exception:
                        tasinan.append(y0)
                cb.onProgress(100.0, 0.0, 0.0, 0.0, 0, "Tamam")
                return _j({"dosya": tasinan[0], "adet": len(tasinan),
                           "dosyalar": tasinan,
                           "boyut_mb": round(sum(os.path.getsize(x)
                                                 for x in tasinan) / 1048576.0, 1)})
        if info.get("_type") == "playlist":
            e = [x for x in (info.get("entries") or []) if x]
            if e:
                info = e[0]
        rd = (info.get("requested_downloads") or [{}])[0]
        yol = rd.get("filepath")
        if not yol or not os.path.isfile(yol):
            raise RuntimeError("dosya olusmadi")
        hedef = os.path.join(outdir, ad + os.path.splitext(yol)[1])
        # not: uzanti yt-dlp'nin urettigi gercek dosyadan alinir (mp4/mkv/webm)
        if os.path.abspath(yol) != os.path.abspath(hedef):
            if os.path.isfile(hedef):
                os.remove(hedef)
            os.replace(yol, hedef)
        # Bu is sirasinda olusan altyazi dosyalari: videonun yanina tasi
        altyazilar = _altyazi_tasi(yt_klasor, outdir, ad)
        _sil_klasor(yt_klasor)

        return _j({"dosya": hedef,
                   "altyazi": (altyazilar[0] if altyazilar else ""),
                   "altyazilar": altyazilar,
                   "boyut_mb": round(os.path.getsize(hedef) / 1048576.0, 1)})
    except Exception as e:
        mesaj = "%s: %s" % (type(e).__name__, str(e)[:1500])
        # Alt yazi gibi yardimci dosyalari da say, ama karar segmentler icin:
        kalan = 0
        try:
            if klasor and os.path.isdir(klasor):
                kalan = _klasor_bayt(klasor)
        except Exception:
            kalan = 0
        if "IPTAL" in str(e):
            try:
                if klasor and os.path.isdir(klasor):
                    _sil_bos(klasor)
            except Exception:
                pass
            return _j({"hata": mesaj, "iptal": True,
                       "devam": klasor if (klasor and os.path.isdir(klasor)
                                           and _klasor_dolu(klasor)) else ""})
        # ONEMLI: hata olsa bile yarim segmentleri KAYBETME. Sonraki deneme
        # "devam" klasorunu gorur ve bastan indirmez (tekrar tekrar indirme
        # sikayetinin kok nedeni buydu).
        devam_yol = ""
        try:
            if klasor and os.path.isdir(klasor) and _devam_var_mi(klasor):
                devam_yol = klasor
        except Exception:
            devam_yol = ""
        return _j({"hata": mesaj, "devam": devam_yol,
                   "kismi_mb": round(kalan / 1048576.0, 1) if kalan else 0})


def altyazi_indir(url, dil, oto, klasor, ad, hj="", workdir="", ffmpeg_bin=""):
    """Tek bir videonun alt yazisini indirir (videoyu indirmeden).

    Zaten inmis bir dosyanin yanina altyazi eklemek icin kullanilir.
    """
    try:
        yt_dlp = _yt()
    except Exception as e:
        return _j({"hata": "yt-dlp yok: %s" % e})
    dil = (dil or "tr").strip()
    try:
        os.makedirs(klasor, exist_ok=True)
        tmp = tempfile.mkdtemp(prefix=".alt_", dir=klasor)
        o = _ydl_opts(tmp, hj, probe=True, ffmpeg_bin=ffmpeg_bin)
        o["skip_download"] = True
        o["writesubtitles"] = not int(oto or 0)
        o["writeautomaticsub"] = bool(int(oto or 0))
        o["subtitleslangs"] = [dil]
        o["subtitlesformat"] = "srt/vtt/best" if _ff_calisir(ffmpeg_bin) \
            else "vtt/srt/best"
        with yt_dlp.YoutubeDL(o) as y:
            y.download([url])
        yollar = _altyazi_tasi(tmp, klasor, ad)
        _sil_klasor(tmp)
        if not yollar:
            return _j({"hata": "Bu dilde alt yazi bulunamadi: " + dil})
        return _j({"dosya": yollar[0], "altyazilar": yollar})
    except Exception as e:
        return _j({"hata": "%s: %s" % (type(e).__name__, str(e)[:800])})


def liste_info(url, hj="", workdir="", ffmpeg_bin="", limit=200):
    """Oynatma listesi / kanal: tek video yerine TUM girdileri listeler.

    Kotlin tarafi her girdiyi ayri is olarak kuyruga ekler; boylece her
    bolumun kendi ilerlemesi, iptali ve kalitesi olur (sessiz kayip yok).
    """
    try:
        yt_dlp = _yt()
        with yt_dlp.YoutubeDL(
                _ydl_opts(workdir, hj, probe=True, ffmpeg_bin=ffmpeg_bin,
                          liste=True)) as y:
            info = y.extract_info(url, download=False)
        ogeler = []
        baslik = info.get("title") or info.get("id") or "liste"
        girdiler = info.get("entries") if info.get("_type") == "playlist" else [info]
        for e in (girdiler or []):
            if not e:
                continue
            u = (e.get("webpage_url") or e.get("url") or "")
            if not u.startswith("http"):
                continue
            ogeler.append({
                "ad": (e.get("title") or e.get("id") or "video"),
                "url": u,
                "sure": e.get("duration") or 0,
            })
            if len(ogeler) >= limit:
                break
        return _j({"baslik": baslik, "adet": len(ogeler),
                   "playlist": info.get("_type") == "playlist",
                   "tur": "liste", "ogeler": ogeler})
    except Exception as e:
        return _j({"hata": "%s: %s" % (type(e).__name__, str(e)[:300])})


_BOLUM = re.compile(
    r"(bolum|bölüm|episode|sezon|season|izle|watch|/video|/dizi|/film|"
    r"/series|/ep-|/e\d|/s\d)", re.I)


def bolum_tara(url, hj="", workdir="", filtre=""):
    """Takip listesi icin: sayfadaki bolum baglantilarini (ve iframe'leri) toplar."""
    h = _hdr(hj)
    h["Accept"] = "text/html,application/xhtml+xml,*/*"
    gorulen = set()
    baglantilar = []
    baslik = [""]

    def topla(u, derinlik):
        if u in gorulen or derinlik < 0:
            return
        gorulen.add(u)
        try:
            raw, final = _get(u, h, limit=6000000, timeout=30)
            metin = raw.decode("utf-8", "ignore")
        except Exception:
            return
        if not baslik[0]:
            m = re.search(r"(?is)<title[^>]*>(.*?)</title>", metin)
            if m:
                baslik[0] = re.sub(r"\s+", " ", m.group(1)).strip()[:160]
        for m in re.finditer(
                r"(?is)<a\b[^>]*href=[\"']([^\"']+)[\"'][^>]*>(.*?)</a>", metin):
            href, etiket = m.group(1), m.group(2)
            etiket = re.sub(r"(?s)<[^>]+>", " ", etiket)
            etiket = re.sub(r"\s+", " ", etiket).strip()[:120]
            if href.startswith("#") or href.startswith("javascript"):
                continue
            a = urllib.parse.urljoin(final, href)
            if not a.startswith("http"):
                continue
            if filtre and (filtre.lower() not in a.lower()):
                continue
            if not _BOLUM.search(a) and not re.search(r"\d", etiket):
                continue
            if any(x["url"] == a for x in baglantilar):
                continue
            baglantilar.append({"ad": etiket or a.rsplit("/", 1)[-1][:80], "url": a})
            if len(baglantilar) >= 300:
                return
        for m in re.finditer(r"(?is)<iframe[^>]+src=[\"']([^\"']+)[\"']", metin):
            a = urllib.parse.urljoin(final, m.group(1))
            if a.startswith("http"):
                topla(a, derinlik - 1)

    topla(url, 1)
    return _j({"baslik": baslik[0], "adet": len(baglantilar),
               "bolumler": baglantilar, "tur": "bolum"})


_FF_URL = ("https://johnvansickle.com/ffmpeg/releases/"
           "ffmpeg-release-arm64-static.tar.xz")


def ffmpeg_guncelle(hedef_klasor, adres=_FF_URL):
    """Yeni ffmpeg ikilisini indirir, acar ve hedef klasore koyar.

    APK icindeki libffmpeg.so 3.3.2 ve -bandwidth desteklemiyor. Bu fonksiyon
    ile 6.x/7.x statik ikili indirilir; Yol.kur bu dosyayi tercih eder.
    """
    import tarfile
    try:
        os.makedirs(hedef_klasor, exist_ok=True)
        gecici = os.path.join(hedef_klasor, "ffmpeg.tar.xz")
        tamam = 0
        req = urllib.request.Request(adres, headers={"User-Agent": UA})
        with urllib.request.urlopen(req, timeout=120) as r:
            toplam = int(r.headers.get("Content-Length") or 0)
            with open(gecici, "wb") as f:
                while True:
                    _iptal_kontrol()
                    b = r.read(262144)
                    if not b:
                        break
                    f.write(b)
                    tamam += len(b)
        ikili = ""
        sur_arsiv = ""
        with tarfile.open(gecici, "r:xz") as t:
            for uye in t.getmembers():
                if not sur_arsiv:
                    mm = re.search(r"ffmpeg-([0-9][0-9.]*)-static", uye.name)
                    if mm:
                        sur_arsiv = mm.group(1)
                if uye.isfile() and uye.name.rstrip("/").endswith("/ffmpeg"):
                    g = t.extractfile(uye)
                    if g is None:
                        continue
                    hedef = os.path.join(hedef_klasor, "ffmpeg")
                    with open(hedef, "wb") as out:
                        out.write(g.read())
                    os.chmod(hedef, 0o755)
                    ikili = hedef
                    break
        try:
            os.remove(gecici)
        except Exception:
            pass
        if not ikili or not os.path.isfile(ikili):
            return _j({"hata": "arsivde ffmpeg ikilisi bulunamadi"})
        sur = ""
        try:
            r2 = subprocess.run([ikili, "-version"], capture_output=True, text=True,
                                timeout=60)
            satir = (r2.stdout or "").splitlines()
            if satir:
                sur = satir[0][:120]
        except Exception:
            pass
        if not sur and sur_arsiv:
            # ikili bu cihazda calistirilamazsa (Android 10+ W^X) surumu arsiv adindan
            sur = "ffmpeg " + sur_arsiv + "-static (arsiv adindan)"
        return _j({"dosya": ikili, "surum": sur,
                   "boyut": round(os.path.getsize(ikili) / 1048576.0, 1),
                   "bandwidth": _bw_destek(ikili)})
    except Exception as e:
        return _j({"hata": "%s: %s" % (type(e).__name__, str(e)[:300])})



def _boyut(url, h):
    """Uzak dosyanin boyutu (bayt). HEAD, olmazsa Range ile."""
    hh = dict(h)
    try:
        req = urllib.request.Request(url, headers=hh, method="HEAD")
        with urllib.request.urlopen(req, timeout=20) as r:
            n = r.headers.get("Content-Length")
            if n:
                return int(n)
    except Exception:
        pass
    try:
        hh2 = dict(h)
        hh2["Range"] = "bytes=0-0"
        req = urllib.request.Request(url, headers=hh2)
        with urllib.request.urlopen(req, timeout=20) as r:
            cr = r.headers.get("Content-Range") or ""
            # "bytes 0-0/123456"
            if "/" in cr:
                return int(cr.rsplit("/", 1)[1])
    except Exception:
        pass
    return 0


def akis_bilgi(url, hj="", workdir="", limit=10):
    """Akisi INDIRMEDEN once: sure, kaliteler ve tahmini boyut.

    Ekranin "Indir"e basmadan once "ne kadar uzun / hangi kalite / kac MB"
    gostermesini saglar. En fazla 3 istek yapar (master + bir varyant + HEAD).
    """
    h = _hdr(hj)
    try:
        raw, final = _get(url, h, limit=4000000, timeout=30)
    except Exception as e:
        return _j({"hata": "ulasilamadi: %s" % str(e)[:160]})
    if _mp4_mu(raw):
        n = _boyut(url, h)
        return _j({"tur": "dosya", "sure": None, "canli": False,
                   "drm": False, "aes": False, "boyut_mb":
                   (round(n / 1048576.0, 1) if n else 0),
                   "secenekler": [{"etiket": "Tek dosya", "kalite": 0,
                                   "kbps": 0, "mb": (round(n / 1048576.0, 1) if n else 0),
                                   "url": final}]})
    metin = raw.decode("utf-8", "ignore")
    if "#EXTM3U" not in metin.upper():
        # WebVTT tek dosya olabilir
        if "WEBVTT" in metin[:400].upper() or "-->" in metin:
            return _j({"tur": "altyazi", "sure": None, "secenekler": [],
                       "uzanti": ".vtt", "altyazilar": [],
                       "boyut_mb": round(len(raw) / 1048576.0, 2)})
        return _j({"hata": "manifest degil"})
    try:
        d = parse_m3u8(metin, final)
    except Exception as e:
        return _j({"hata": "cozulemedi: %s" % str(e)[:160]})
    if d.get("tip") == "ALTYAZI":
        return _j({"tur": "altyazi", "sure": round(d["duration"], 1),
                   "secenekler": [], "uzanti": ".vtt", "altyazilar": [],
                   "parca": len(d["segments"])})

    sonuc = {"tur": "hls", "canli": bool(d["live"]), "aes": bool(d["aes"]),
             "drm": bool(d["drm"]), "sure": 0.0, "secenekler": [],
             "uzanti": d.get("uzanti") or "",
             "altyazilar": d.get("altyazilar") or []}

    if d["master"] and d["variants"]:
        vs = sorted(d["variants"], key=lambda x: -(x["h"] or 0))[:limit]
        # sure: en yuksek kaliteli varyantin medya listesinden
        sure = 0.0
        uzanti = d.get("uzanti") or ""
        d2 = None
        try:
            r2, f2 = _get(vs[0]["url"], h, limit=6000000, timeout=30)
            d2 = parse_m3u8(r2.decode("utf-8", "ignore"), f2)
            sure = d2["duration"]
            uzanti = d2.get("uzanti") or uzanti
        except Exception:
            pass
        sonuc["sure"] = round(sure, 1)
        sonuc["uzanti"] = uzanti
        # 6.31: parca sayisi + diller (1DM tarzi liste icin)
        try:
            sonuc["parca"] = len((d2 or {}).get("segments") or [])
        except Exception:
            sonuc["parca"] = 0
        try:
            diller = []
            for a in (d.get("audio") or []):
                ad = DIL.get(a["lang"], a["name"] or a["lang"])
                if ad and ad not in diller:
                    diller.append(ad)
            sonuc["diller"] = diller
        except Exception:
            sonuc["diller"] = []
        try:
            sonuc["uzanti_her"] = (d2 or {}).get("uzanti") or uzanti
        except Exception:
            pass
        for v in vs:
            bw = v["bw"] or 0
            mb = (bw / 8.0 * sure / 1048576.0) if (bw and sure) else 0
            coz = ("%dx%d" % (v["w"], v["h"])) if (v.get("w") and v.get("h")) else ""
            sonuc["secenekler"].append({
                "etiket": ("%dp" % v["h"]) if v["h"] else "?",
                "kalite": v["h"] or 0,
                "cozunurluk": coz,
                "fps": (v.get("fps") or ""),
                "kbps": int(bw / 1000),
                "hiz": ("%.1f Mbps" % (bw / 1000000.0)) if bw >= 1000000
                       else (("%d kbps" % (bw // 1000)) if bw else ""),
                "uzanti": uzanti,
                "mb": round(mb, 1) if mb else 0,
                "sure": round(sure, 1),
                "url": v["url"]})
        # Ayri ses akislari: "ses indir" secenegi (hdfilmcehennemi gibi)
        for au in (d["audio"] or []):
            amb = round(128000 / 8.0 * sure / 1048576.0, 1) if sure else 0
            sonuc["secenekler"].append({
                "etiket": "Ses — " + DIL.get(au["lang"], au["name"] or au["lang"]),
                "kalite": 0, "kbps": 128, "hiz": "128 kbps",
                "uzanti": uzanti, "ses_only": 1, "ses_dil": au["lang"],
                "mb": amb, "url": au["url"]})
        if not sonuc["secenekler"]:
            return _j({"hata": "varyant yok"})
        return _j(sonuc)

    # tek kalite: segment boyutundan tahmin
    segs = d["segments"]
    sure = d["duration"]
    toplam_mb = 0
    if segs and sure:
        try:
            n = _boyut(segs[0], h)
            if n:
                toplam_mb = round(n * len(segs) / 1048576.0, 1)
        except Exception:
            pass
    sonuc["sure"] = round(sure, 1)
    sonuc["secenekler"] = [{
        "etiket": "Tek kalite", "kalite": 0, "kbps": 0,
        "uzanti": d.get("uzanti") or "",
        "mb": toplam_mb, "url": final,
        "parca": len(segs)}]
    return _j(sonuc)


def hiz_destek(ffmpeg_bin=""):
    """Hiz siniri bu cihazda hangi yolda uygulanabilir?"""
    try:
        ff_ok = bool(ffmpeg_bin and os.path.isfile(ffmpeg_bin)
                     and _bw_destek(ffmpeg_bin))
    except Exception:
        ff_ok = False
    return _j({"yt": True, "segment": True, "ffmpeg": ff_ok})


def surum():
    try:
        import yt_dlp
        return _j({"yt_dlp": yt_dlp.version.__version__, "python": sys.version.split()[0]})
    except Exception as e:
        return _j({"yt_dlp": "", "python": sys.version.split()[0], "hata": str(e)})


def guncelle(hedef_klasor):
    """yt-dlp'nin son surumunu indirir ve hedef klasore cikarir.
    APK guncellemesi gerekmeden YouTube degisikliklerini yakalar."""
    try:
        import urllib.request
        import zipfile
        import io
        url = "https://pypi.org/pypi/yt-dlp/json"
        req = urllib.request.Request(url, headers={"User-Agent": UA})
        with urllib.request.urlopen(req, timeout=30) as r:
            veri = json.loads(r.read().decode("utf-8", "ignore"))
        surum = veri["info"]["version"]
        wheel = None
        for f in veri["urls"]:
            if f.get("filename", "").endswith(".whl"):
                wheel = f
                break
        if not wheel:
            return _j({"hata": "wheel bulunamadi"})
        os.makedirs(hedef_klasor, exist_ok=True)
        req2 = urllib.request.Request(wheel["url"], headers={"User-Agent": UA})
        with urllib.request.urlopen(req2, timeout=120) as r:
            paket = r.read()
        with zipfile.ZipFile(io.BytesIO(paket)) as z:
            z.extractall(hedef_klasor)
        yt_dizin(hedef_klasor)
        try:
            yt = _yt()
            gercek = yt.version.__version__
        except Exception:
            gercek = surum
        return _j({"ok": True, "surum": gercek,
                   "boyut": round(len(paket) / 1048576.0, 2)})
    except Exception as e:
        return _j({"hata": "%s: %s" % (type(e).__name__, str(e)[:200])})


def tani(ffmpeg_bin=""):
    """Saglik kontrolu: hangi bilesen calisiyor?"""
    d = {"python": sys.version.split()[0]}
    try:
        import yt_dlp
        d["yt_dlp"] = yt_dlp.version.__version__
    except Exception as e:
        d["yt_dlp"] = "yok"
        d["yt_dlp_hata"] = str(e)[:120]
    d["ffmpeg"] = bool(ffmpeg_bin and os.path.isfile(ffmpeg_bin))
    if d["ffmpeg"]:
        try:
            r = subprocess.run([ffmpeg_bin, "-version"], capture_output=True,
                               text=True, timeout=15)
            d["ffmpeg_surum"] = (r.stdout or "").splitlines()[0][:60] if r.returncode == 0 else ""
        except Exception as e:
            d["ffmpeg_hata"] = str(e)[:120]
    d["cerez"] = bool(_CEREZ and os.path.isfile(_CEREZ))
    d["yazilabilir"] = os.access("/tmp", os.W_OK)
    return _j(d)
