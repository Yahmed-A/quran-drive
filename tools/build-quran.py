"""Build quran.json (bundled in the app) from api.quran.com.
Format: {"c":[[id,name,arabic,ayat],...], "v":[[surah,ayah,page,juz,hizb,[word,...]],...]}
A word is "uthmani" or ["uthmani","imlaei"] when the plain spelling differs. Word audio = wbw/SSS_AAA_WWW.mp3."""
import json, urllib.request, time, os
API = "https://api.quran.com/api/v4"
def get(u):
    for i in range(4):
        try: return json.load(urllib.request.urlopen(urllib.request.Request(u, headers={"User-Agent": "quran-drive-build"}), timeout=30))
        except Exception:
            time.sleep(2 + i * 3)
    raise SystemExit("failed: " + u)
ch = get(API + "/chapters?language=en")["chapters"]
out = {"c": [[c["id"], c["name_simple"], c["name_arabic"], c["verses_count"]] for c in ch], "v": []}
for c in ch:
    page = 1
    while page:
        d = get(f"{API}/verses/by_chapter/{c['id']}?words=true&word_fields=text_uthmani,text_imlaei&fields=page_number,juz_number,hizb_number&per_page=50&page={page}")
        for v in d["verses"]:
            ws = []
            for w in v["words"]:
                if w["char_type_name"] != "word": continue
                u, im = w["text_uthmani"], (w.get("text_imlaei") or w["text_uthmani"])
                ws.append(u if im == u else [u, im])
            out["v"].append([c["id"], v["verse_number"], v["page_number"], v["juz_number"], v["hizb_number"], ws])
        page = d["pagination"]["next_page"]
    print(c["id"], end=" ", flush=True)
dst = os.path.join(os.path.dirname(__file__), "..", "quran.json")
json.dump(out, open(dst, "w"), ensure_ascii=False, separators=(",", ":"))
print("\nverses", len(out["v"]), "words", sum(len(v[5]) for v in out["v"]), "bytes", os.path.getsize(dst))
