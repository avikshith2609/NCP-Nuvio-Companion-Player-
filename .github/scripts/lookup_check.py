# Port of TitleLookup.search (Kotlin) to check it against many international titles
import json, re, sys, time, unicodedata, urllib.parse, urllib.request

APP = "NCP/1.0 (https://github.com/avikshith2609/NCP-Nuvio-Companion-Player-) okhttp"
BROWSER = "Mozilla/5.0 (Linux; Android 16) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Mobile Safari/537.36"
CINEMETA = "https://v3-cinemeta.strem.io"
STOP = {"the", "a", "an", "and", "of", "part", "chapter"}

def get(url, ua=APP):
    try:
        req = urllib.request.Request(url, headers={"User-Agent": ua, "Accept": "application/json"})
        with urllib.request.urlopen(req, timeout=25) as r:
            return json.loads(r.read().decode("utf-8"))
    except Exception as e:
        return None

def norm(s):
    s = unicodedata.normalize("NFKD", s.lower())
    s = "".join(c for c in s if not unicodedata.category(c).startswith("M"))
    s = s.replace("&", " and ").replace("×", " x ")
    return re.sub(r"[^\w]+|_", " ", s).strip()

def words(s):
    return {w for w in norm(s).split(" ") if w and w not in STOP}

def year_of(m):
    g = re.match(r"(\d{4})", str(m.get("releaseInfo") or m.get("year") or ""))
    return int(g.group(1)) if g else None

def fits(y, wy, series):
    if y is None or wy is None: return True
    return y <= wy + 1 if series else abs(y - wy) <= 1

def close(title, wy, series, cands):
    ww = words(title); wj = norm(title).replace(" ", "")
    if not ww: return None
    for c in cands:
        if fits(c[2], wy, series) and (norm(c[1]).replace(" ", "") == wj or words(c[1]) == ww): return c
    if series or wy is None: return None
    for c in cands:
        if c[2] is None or abs(c[2] - wy) > 1: continue
        o = words(c[1]); small, big = (ww, o) if len(ww) <= len(o) else (o, ww)
        if small and small <= big and any(not w.isdigit() for w in small): return c
    return None

def full(t, i):
    d = get(f"{CINEMETA}/meta/{t}/{i}.json")
    return (d or {}).get("meta")

def catalogue(title, wy, series, t):
    d = get(f"{CINEMETA}/catalog/{t}/top/search={urllib.parse.quote(title)}.json") or {}
    res = [m for m in (d.get("metas") or []) if str(m.get("imdb_id") or m.get("id")).startswith("tt")]
    want = norm(title); name_only = []; prefix = None
    for m in res:
        n = norm(m.get("name") or ""); y = year_of(m)
        same = wy is not None and y is not None and abs(y - wy) <= 1
        if n == want:
            if wy is None or same: return "catalog", m
            if y is None or series: name_only.append(m)
        elif not series and same and prefix is None and n and (want.startswith(n + " ") or n.startswith(want + " ")):
            prefix = m
    if prefix: return "prefix", prefix
    if len(name_only) == 1: return "nameonly", name_only[0]
    if len(name_only) > 1: return "AMBIGUOUS", None
    checked = 0
    for m in res:
        if checked >= 3: break
        if norm(m.get("name") or "") == want: continue
        checked += 1
        f = full(t, m.get("imdb_id") or m.get("id"))
        if f and norm(f.get("name") or "") == want and fits(year_of(f), wy, series): return "meta-page", f
    c = close(title, wy, series, [(m.get("imdb_id") or m.get("id"), m.get("name") or "", year_of(m)) for m in res])
    if c: return "close", next(m for m in res if (m.get("imdb_id") or m.get("id")) == c[0])
    return None, None

def imdb(title, wy, series, t, ua):
    d = get("https://v3.sg.media-imdb.com/suggestion/x/" + urllib.parse.quote(title.lower()) + ".json", ua)
    if d is None: return "IMDB-BLOCKED", None
    kinds = ("TV series", "TV mini-series") if series else ("feature", "TV movie")
    allr = d.get("d") or []
    first_ok = bool(allr) and str(allr[0].get("id", "")).startswith("tt") and allr[0].get("q") in kinds
    cands = [(x["id"], x.get("l") or "", x.get("y")) for x in allr if str(x.get("id", "")).startswith("tt") and x.get("q") in kinds]
    want = norm(title); how = "imdb-exact"
    pick = next((c for c in cands if norm(c[1]) == want and fits(c[2], wy, series)), None)
    if not pick:
        pick = close(title, wy, series, cands); how = "imdb-close"
    if not pick and not series and wy is not None and cands and cands[0][2] and abs(cands[0][2] - wy) <= 1:
        pick = cands[0]; how = "imdb-aka"
    elif not pick and series and first_ok and fits(cands[0][2], wy, True):
        pick = cands[0]; how = "imdb-aka-show"
    if not pick: return None, None
    f = full(t, pick[0])
    return how, (f if f and (f.get("imdb_id") or f.get("id")) == pick[0] else {"id": pick[0], "name": pick[1], "releaseInfo": pick[2]})

def search(title, year, series, ua):
    t = "series" if series else "movie"
    how, m = catalogue(title, year, series, t)
    if m is not None or how == "AMBIGUOUS": return how, m
    return imdb(title, year, series, t, ua)

def find(title, year, series, ua=BROWSER):
    how, m = search(title, year, series, ua)
    if m is None and year is not None and not series:
        how, m = search(f"{title} {year}", None, False, ua)
        how = (how or "") + "+retry"
    return how, m

# (title as it might be sent, year, series, expected IMDb id or None)
tests = [
    ("Pushpa 2: The Rule", 2024, False, "tt16539454"), ("Pushpa: The Rule - Part 2", 2024, False, "tt16539454"),
    ("Laapataa Ladies", 2023, False, "tt21626284"), ("Lost Ladies", 2023, False, "tt21626284"),
    ("Kantara Chapter 1", 2025, False, "tt26439764"), ("Kantara: A Legend - Chapter 1", 2025, False, "tt26439764"),
    ("Gisaengchung", 2019, False, "tt6751668"), ("Sen to Chihiro no kamikakushi", 2001, False, "tt0245429"),
    ("Kimi no na wa.", 2016, False, "tt5311514"), ("Amelie", 2001, False, "tt0211915"),
    ("Le fabuleux destin d'Amélie Poulain", 2001, False, "tt0211915"), ("La sociedad de la nieve", 2023, False, "tt16277242"),
    ("Im Westen nichts Neues", 2022, False, "tt1016150"), ("Gojira -1.0", 2023, False, "tt23289160"),
    ("Busanhaeng", 2016, False, "tt5700672"), ("Bahubali: The Beginning", 2015, False, "tt2631186"),
    ("KGF Chapter 2", 2022, False, "tt10698680"), ("K.G.F. Chapter 2", 2022, False, "tt10698680"),
    ("Kalki 2898-AD", 2024, False, "tt12735488"), ("Animal", 2023, False, "tt13751694"), ("Jawan", 2023, False, "tt15354916"),
    ("Leo", 2023, False, "tt15654328"), ("Stree 2: Sarkate Ka Aatank", 2024, False, "tt27510174"),
    ("Bhool Bhulaiyaa 3", 2024, False, None), ("Singham Again", 2024, False, None), ("Devara: Part 1", 2024, False, None),
    ("Salaar: Part 1 - Ceasefire", 2023, False, None), ("Hanu-Man", 2024, False, None), ("Fighter", 2024, False, None),
    ("Dunki", 2023, False, None), ("Pathaan", 2023, False, None), ("Tumbbad", 2018, False, None), ("Drishyam 2", 2022, False, None),
    ("Demon Slayer: Kimetsu no Yaiba - The Movie: Infinity Castle", 2025, False, "tt32820897"),
    ("Wonder Woman 1984", 2020, False, None), ("Blade Runner 2049", 2017, False, "tt1856101"), ("Dune: Part One", 2021, False, None),
    ("Dan Da Dan", None, True, "tt30217403"), ("DAN DA DAN", None, True, "tt30217403"), ("Fool Night", None, True, "tt43613803"),
    ("Shogun", 2024, True, None), ("Squid Game", None, True, "tt10919420"), ("Money Heist", None, True, "tt6468322"),
    ("La Casa de Papel", None, True, None), ("Attack on Titan", None, True, "tt2560140"),
    ("Frieren: Beyond Journey’s End", None, True, "tt22248376"), ("Spy×Family", None, True, "tt13706018"),
    ("One Punch Man", None, True, "tt4508902"), ("Oshi No Ko", None, True, "tt21030032"), ("Re:ZERO -Starting Life in Another World-", None, True, None),
    ("That Time I Got Reincarnated as a Slime", None, True, None), ("My Hero Academia", None, True, None), ("Naruto Shippuden", None, True, None),
    ("Mirzapur", None, True, "tt6473300"), ("Panchayat", None, True, "tt12004706"), ("The Family Man", None, True, "tt9544034"),
    ("Kota Factory", None, True, "tt9432978"), ("Gullak", None, True, None), ("Aspirants", None, True, None), ("Farzi", None, True, None),
    ("Scam 1992", None, True, None), ("Lupin", None, True, "tt2531336"), ("Kingdom", None, True, "tt6611916"),
    ("Crash Landing on You", None, True, None), ("Queen of Tears", None, True, None), ("Physical: 100", None, True, None),
    ("The Glory", None, True, None), ("Narcos: Mexico", None, True, None), ("Elite", None, True, None),
    ("Shingeki no Kyojin", None, True, "tt2560140"), ("Kimetsu no Yaiba", None, True, "tt9335498"),
    ("Sousou no Frieren", None, True, "tt22248376"), ("Ore dake Level Up na Ken", None, True, "tt21209876"),
    ("Scam 1992", None, True, "tt12392504"), ("Scam", 1992, True, "tt12392504"), ("Ojingeo Geim", None, True, "tt10919420"),
    ("Sacred Games", None, True, "tt6077448"), ("Fûru Naito", None, True, "tt43613803"),
    # nothing should be found for these (home videos named like shows or films)
    ("Our Trip To Grandmas", None, True, None), ("Birthday Party", 2021, False, None), ("Vacation Day", None, True, None),
    ("Wedding Highlights", 2019, False, None), ("Zxqv Unknown Thing", None, True, None),
]
print("IMDb with the app's user agent:", "ok" if get("https://v3.sg.media-imdb.com/suggestion/x/parasite.json", APP) else "BLOCKED")
print("IMDb with a browser user agent:", "ok" if get("https://v3.sg.media-imdb.com/suggestion/x/parasite.json", BROWSER) else "BLOCKED")
bad = 0
for title, year, series, expect in tests:
    how, m = find(title, year, series)
    got = (m or {}).get("imdb_id") or (m or {}).get("id")
    flag = "" if expect is None or got == expect else "   <-- expected " + expect
    if flag: bad += 1
    print(f"{str(how):18} {title!r:62} -> {got} {(m or {}).get('name')} {year_of(m or {})}{flag}")
    time.sleep(0.1)
print("wrong or missing:", bad)
