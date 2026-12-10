import json, re, sys, time, unicodedata, urllib.parse, urllib.request

UA = "NCP/1.0 (https://github.com/avikshith2609/NCP-Nuvio-Companion-Player-) okhttp"
CINEMETA = "https://v3-cinemeta.strem.io"

def get(url, ua=UA):
    try:
        req = urllib.request.Request(url, headers={"User-Agent": ua, "Accept": "application/json"})
        with urllib.request.urlopen(req, timeout=25) as r:
            return json.loads(r.read().decode("utf-8"))
    except Exception as e:
        return {"__error": str(e)}

def norm(s, strip=False):
    s = s.lower().replace("&", " and ")
    if strip:
        s = "".join(c for c in unicodedata.normalize("NFKD", s) if not unicodedata.combining(c))
    return re.sub(r"[^\w]+|_", " ", s).strip()

def year_of(m):
    r = str(m.get("releaseInfo") or m.get("year") or "")
    g = re.match(r"(\d{4})", r)
    return int(g.group(1)) if g else None

def lookup(title, year, series, strip=False):
    t = "series" if series else "movie"
    q = urllib.parse.quote(title)
    d = get(f"{CINEMETA}/catalog/{t}/top/search={q}.json")
    metas = [m for m in (d.get("metas") or []) if str(m.get("imdb_id") or m.get("id")).startswith("tt")]
    want = norm(title, strip)
    others = []
    for m in metas:
        n = norm(m.get("name") or "", strip)
        y = year_of(m)
        if n == want and (year is None or (y and abs(y - year) <= 1) or series or y is None):
            return "catalog", m.get("imdb_id") or m.get("id"), m.get("name"), y
        if n != want and len(others) < 3:
            others.append(m.get("imdb_id") or m.get("id"))
    for i in others:
        mm = (get(f"{CINEMETA}/meta/{t}/{i}.json").get("meta") or {})
        y = year_of(mm)
        if norm(mm.get("name") or "", strip) == want and (year is None or y is None or series or abs(y - year) <= 1):
            return "meta-top3", i, mm.get("name"), y
    # IMDb suggestions
    s = get("https://v3.sg.media-imdb.com/suggestion/x/" + urllib.parse.quote(title.lower()) + ".json", ua="Mozilla/5.0")
    kinds = ("TV series", "TV mini-series") if series else ("feature", "TV movie")
    names = [(x.get("id"), x.get("l"), x.get("y"), x.get("q")) for x in (s.get("d") or [])][:6]
    for x in s.get("d") or []:
        if not str(x.get("id", "")).startswith("tt") or x.get("q") not in kinds:
            continue
        if norm(x.get("l") or "", strip) == want and (year is None or x.get("y") is None or series or abs(x["y"] - year) <= 1):
            return "imdb", x["id"], x.get("l"), x.get("y")
    return "MISS", None, [(m.get("name"), year_of(m)) for m in metas[:4]], names

tests = [
    ("Parasite", 2019, False), ("Spirited Away", 2001, False), ("Your Name.", 2016, False), ("RRR", 2022, False),
    ("Pushpa 2: The Rule", 2024, False), ("Jawan", 2023, False), ("Animal", 2023, False), ("Stree 2", 2024, False),
    ("Kalki 2898 AD", 2024, False), ("Dangal", 2016, False), ("3 Idiots", 2009, False),
    ("Baahubali: The Beginning", 2015, False), ("K.G.F: Chapter 2", 2022, False), ("Kantara", 2022, False),
    ("Society of the Snow", 2023, False), ("All Quiet on the Western Front", 2022, False),
    ("Godzilla Minus One", 2023, False), ("Train to Busan", 2016, False), ("Amélie", 2001, False), ("Amelie", 2001, False),
    ("Pan's Labyrinth", 2006, False), ("Laapataa Ladies", 2023, False), ("12th Fail", 2023, False),
    ("Manjummel Boys", 2024, False), ("Leo", 2023, False), ("Vikram", 2022, False), ("The Handmaiden", 2016, False),
    ("Oldboy", 2003, False), ("Crouching Tiger, Hidden Dragon", 2000, False), ("Perfect Days", 2023, False),
    ("Lucky Baskhar", 2024, False), ("Sitaare Zameen Par", 2025, False), ("Coolie", 2025, False), ("War 2", 2025, False),
    ("Saiyaara", 2025, False), ("Kantara: Chapter 1", 2025, False), ("Demon Slayer: Kimetsu no Yaiba Infinity Castle", 2025, False),
    ("Chainsaw Man - The Movie: Reze Arc", 2025, False), ("The Boy and the Heron", 2023, False), ("Suzume", 2022, False),
    ("Attack on Titan", None, True), ("Demon Slayer: Kimetsu no Yaiba", None, True), ("Squid Game", None, True),
    ("Money Heist", None, True), ("Dark", None, True), ("Solo Leveling", None, True),
    ("Frieren: Beyond Journey's End", None, True), ("Jujutsu Kaisen", None, True), ("Chainsaw Man", None, True),
    ("Fool Night", None, True), ("Sacred Games", None, True), ("Mirzapur", None, True), ("Panchayat", None, True),
    ("Scam 1992: The Harshad Mehta Story", None, True), ("The Family Man", None, True), ("Delhi Crime", None, True),
    ("Lupin", None, True), ("Kingdom", None, True), ("Dan Da Dan", None, True), ("Spy x Family", None, True),
    ("One-Punch Man", None, True), ("Shōgun", None, True), ("Shogun", None, True), ("Alice in Borderland", None, True),
    ("Heeramandi: The Diamond Bazaar", None, True), ("Kota Factory", None, True), ("The Apothecary Diaries", None, True),
    ("Kaiju No. 8", None, True), ("Blue Lock", None, True), ("Vinland Saga", None, True), ("Oshi no Ko", None, True),
    ("Pokémon", None, True), ("When Life Gives You Tangerines", None, True), ("Culinary Class Wars", None, True),
    ("Gyeongseong Creature", None, True), ("Moving", None, True), ("Rana Naidu", None, True), ("Paatal Lok", None, True),
]
for strip in (False, True):
    print("######## diacritics stripped:", strip)
    for title, year, series in tests:
        r = lookup(title, year, series, strip)
        print(f"{r[0]:10} {title!r:48} -> {r[1]} {r[2]} {r[3]}")
        time.sleep(0.15)
