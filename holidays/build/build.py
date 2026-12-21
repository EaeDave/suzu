#!/usr/bin/env python3
"""Builds holidays/br.json, the holiday rules the panel and the Android app read.

Run from anywhere: python3 holidays/build/build.py
Sources, by trust: our own files here (nacional.json, macae-raw.json), then
phsa7/feriados-municipais-br (CC0, every date with its law), then
joaopbini/feriados-brasil (MIT, yearly lists turned into rules). Both
repositories are pinned to a commit, so the output only changes when a pin
does.

Output rule keys (short, since the file holds thousands of rules):
  n   name                     t   "f" holiday, "p" optional day off, "c" commemorative
  d   "MM-DD" every year       e   days from Easter Sunday
  w   [month, weekday 0=Sunday, nth 1-5 or -1 last]
  y   "YYYY-MM-DD" that day only
  de  first year               ate last year            ex  years it does not apply
  h   "<14:00" until, ">13:00" from (half days)
  m   1: a commemorative marked on the calendar (the others only show in the day's line)
  lei, url  the norm and where to read it
"""
import csv, io, json, re, sys, tarfile, unicodedata, urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE.parent / "br.json"
PHSA7 = ("phsa7/feriados-municipais-br", "7ca39810b5aec28ec6aad678b05e40ac231821ad")
JOAO = ("joaopbini/feriados-brasil", "f89f5bd7eac7397b477beb0dd5ce26d5d2449919")
JOAO_YEARS = (2025, 2026)
MACAE = 3302403
WEEKDAYS = ["domingo", "segunda", "terca", "quarta", "quinta", "sexta", "sabado"]


def fetch(url):
    with urllib.request.urlopen(url, timeout=60) as r:
        return r.read()


def plain(s):
    return unicodedata.normalize("NFKD", s).encode("ascii", "ignore").decode().lower()


def rule(src, kind, mark=False):
    """Turns a source entry (phsa7's shape) into an output rule."""
    out = {"n": src["nome"].strip(), "t": kind}
    if src.get("dia"):
        out["y"] = src["dia"]
    elif src.get("data"):
        out["d"] = src["data"]
    elif "pascoa" in src:
        out["e"] = src["pascoa"]
    elif src.get("dia_da_semana"):
        w = src["dia_da_semana"]
        out["w"] = [w["mes"], WEEKDAYS.index(plain(w["dia"]).replace("-feira", "")), w["ordem"]]
    else:
        raise ValueError(f"no date rule: {src}")
    for key, short in (("desde", "de"), ("ate", "ate"), ("exceto", "ex")):
        if src.get(key):
            out[short] = src[key]
    p = src.get("periodo") or {}
    if p.get("ate"):
        out["h"] = "<" + p["ate"]
    elif p.get("apos") or p.get("desde"):
        out["h"] = ">" + (p.get("apos") or p.get("desde"))
    f = src.get("fonte") or {}
    if f.get("norma"):
        out["lei"] = f["norma"]
    if f.get("url"):
        out["url"] = f["url"]
    if mark:
        out["m"] = 1
    return out


def phsa7_files():
    repo, sha = PHSA7
    data = fetch(f"https://codeload.github.com/{repo}/tar.gz/{sha}")
    files = {}
    with tarfile.open(fileobj=io.BytesIO(data)) as tar:
        for m in tar.getmembers():
            if m.isfile() and "/data/" in m.name:
                files[m.name.split("/data/", 1)[1]] = tar.extractfile(m).read().decode()
    return files


def national(files):
    src = json.loads((HERE / "nacional.json").read_text())
    rules = [rule(h, "f") for h in src["feriados"]]
    federal = json.loads(files["pontos-facultativos/federal.json"])
    years, oneoff = set(), []
    # federal.json: {"anos": [{"ano": 2024, "fonte": {...}, "pontos": [...]}, ...]}
    for entry in federal["anos"]:
        years.add(entry["ano"])
        fonte = entry.get("fonte") or {}
        for d in entry["pontos"]:
            oneoff.append(rule({**d, "dia": d["data"], "data": None, "fonte": d.get("fonte") or fonte}, "p"))
    for h in src["facultativos"]:
        rules.append(rule({**h, "exceto": sorted(years), "fonte": src["facultativos_fonte"]}, "p"))
    rules += oneoff
    rules += [rule(h, "c", mark=True) for h in src["comemorativas"]]
    return rules


def states(files):
    out = {}
    for name, text in files.items():
        m = re.fullmatch(r"estados/([A-Z]{2})\.json", name)
        if m:
            out[m.group(1)] = [rule(h, "f") for h in json.loads(text)["feriados"]]
    return out


def joaopbini(nat, st):
    repo, sha = JOAO
    years = {}
    for y in JOAO_YEARS:
        text = fetch(f"https://raw.githubusercontent.com/{repo}/{sha}/dados/feriados/municipal/csv/{y}.csv").decode()
        rows = {}
        for r in csv.reader(io.StringIO(text)):
            if len(r) < 6 or not re.fullmatch(r"\d{2}/\d{2}/\d{4}", r[0]):
                continue
            rows.setdefault(int(r[-1]), set()).add((r[1].strip(), r[0][3:5] + "-" + r[0][:2]))
        years[y] = rows
    fixed_nat = {r["d"] for r in nat if r["t"] == "f" and "d" in r}
    out = {}
    first, last = years[JOAO_YEARS[0]], years[JOAO_YEARS[1]]
    for ibge, entries in last.items():
        uf_fixed = None
        rules, seen = [], set()
        for name, md in sorted(entries):
            p = plain(name)
            if "carnaval" in p:
                continue
            if re.search(r"sexta.*(santa|paixao)|paixao", p):
                r = {"n": "Sexta-feira Santa", "t": "f", "e": -2}
            elif "corpus christi" in p:
                r = {"n": "Corpus Christi", "t": "f", "e": 60}
            elif (name, md) in first.get(ibge, ()):
                if md in fixed_nat:
                    continue
                r = {"n": "Feriado municipal" if p == "feriado municipal" else name, "t": "f", "d": md}
            else:
                continue  # not on the same day both years: no rule to keep
            key = json.dumps(r, sort_keys=True)
            if key not in seen:
                seen.add(key)
                rules.append(r)
        if rules:
            out[ibge] = rules
    return out


def main():
    files = phsa7_files()
    nat = national(files)
    st = states(files)
    cities = joaopbini(nat, st)
    # A state's own fixed holidays listed as municipal (Macaé's 04-23 is RJ's
    # São Jorge) are the state's, not the city's.
    towns = [r for r in csv.DictReader(io.StringIO(files["ibge/municipios.csv"]))]
    uf_of = {int(t["codigo_ibge"]): t["uf"] for t in towns}
    for ibge, rules in list(cities.items()):
        state_days = {r.get("d") for r in st.get(uf_of.get(ibge, ""), []) if r.get("d")}
        kept = [r for r in rules if r.get("d") not in state_days]
        if kept:
            cities[ibge] = kept
        else:
            del cities[ibge]
    for name, text in files.items():
        if re.fullmatch(r"municipios/[A-Z]{2}/\d{7}\.json", name):
            src = json.loads(text)
            cities[int(src["ibge"])] = [rule(h, "f") for h in src["feriados"]]
    macae = json.loads((HERE / "macae-raw.json").read_text())
    kinds = {"feriado": "f", "facultativo": "p", "comemorativa": "c"}
    cities[MACAE] = [rule({**h, **({"dia": f'{h["regra"]["ano"]}-{h["regra"]["data"]}'} if "ano" in h["regra"] else h["regra"])},
                          kinds[h["tipo"]]) for h in macae]
    out = {
        "versao": 1,
        "fontes": [f"{PHSA7[0]}@{PHSA7[1][:7]}", f"{JOAO[0]}@{JOAO[1][:7]}", "holidays/build"],
        "nacional": nat,
        "estados": dict(sorted(st.items())),
        "cidades": {str(k): v for k, v in sorted(cities.items())},
        "municipios": sorted(([int(t["codigo_ibge"]), t["nome"], t["uf"]] for t in towns), key=lambda t: (t[2], plain(t[1]))),
    }
    OUT.write_text(json.dumps(out, ensure_ascii=False, separators=(",", ":")) + "\n")
    print(f"{OUT}: {OUT.stat().st_size // 1024} KB, {len(out['estados'])} states, {len(out['cidades'])} cities, "
          f"{len(out['municipios'])} towns", file=sys.stderr)


if __name__ == "__main__":
    main()
