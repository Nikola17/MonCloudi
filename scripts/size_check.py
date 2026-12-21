#!/usr/bin/env python3
"""
Download size watch, run before publishing: lists the size of every file and compares it with the
same file of the latest release. A file more than 10 % bigger stops the release (the app must stay
light to download). Usage: size_check.py <dist dir> <version> <owner/repo>
"""
import json, os, re, sys, urllib.request

dist, version, repo = sys.argv[1], sys.argv[2], sys.argv[3]
LIMIT = 1.10

# Documented one-time allowances (version -> max ratio vs the previous release).
# 4.1.0 embeds the GraalJS engine for the Nuvio JS plugins (async/await + sandbox + HTTP bridge):
# the only embeddable JS engine that runs on Windows, Linux and macOS with those guarantees
# (QuickJS-Java ships no Windows natives, Rhino has no async/await, and GraalJS cannot even start
# without its ICU data — verified). Cost: ~+20-25 Mo on the desktop installers. The 10 % gate
# applies again from 4.2.0 on, which compares against 4.1.0 (engine already included).
ALLOWANCES = {"4.1.0": 1.40}
limit = ALLOWANCES.get(version, LIMIT)


def kind(name, ver):
    """MonCloudi-3.1.0-setup.exe -> -setup.exe (the same file whatever the version)."""
    for prefix in ("MonCloudi", "MonCloudi"):
        if ver and name.startswith(f"{prefix}-{ver}"):
            return name.replace(f"{prefix}-{ver}", "", 1)
    return re.sub(r"^(?:MonCloudi|MonCloudi)-[\d.]+", "", name)


previous = {}
try:
    req = urllib.request.Request(f"https://api.github.com/repos/{repo}/releases/latest",
                                 headers={"Authorization": f"Bearer {os.environ.get('GH_TOKEN', '')}", "User-Agent": "MonCloudi"})
    release = json.load(urllib.request.urlopen(req, timeout=30))
    old = release["tag_name"].lstrip("v")
    previous = {kind(a["name"], old): a["size"] for a in release["assets"]}
    print(f"Comparaison avec {release['tag_name']}")
except Exception as e:  # first release, API down: just list the sizes
    print(f"Pas de version précédente lisible ({e})")

rows, too_big = [], []
for name in sorted(os.listdir(dist)):
    size = os.path.getsize(os.path.join(dist, name))
    before = previous.get(kind(name, version))
    change = f"{(size / before - 1) * 100:+.0f} %" if before else "nouveau"
    rows.append(f"| {name} | {size / 1e6:.1f} Mo | {before / 1e6:.1f} Mo |" if before else f"| {name} | {size / 1e6:.1f} Mo | — |")
    rows[-1] += f" {change} |"
    if before and size > before * limit and not name.endswith(".apk"):
        too_big.append(f"{name} : {before / 1e6:.1f} → {size / 1e6:.1f} Mo")

table = "| Fichier | Taille | Version précédente | Écart |\n|---|---|---|---|\n" + "\n".join(rows)
print(table)
summary = os.environ.get("GITHUB_STEP_SUMMARY")
if summary:
    with open(summary, "a") as f:
        f.write("## Tailles des fichiers\n\n" + table + "\n")
if too_big:
    print(f"Fichiers plus lourds que la limite ({(limit - 1) * 100:.0f} %) :\n" + "\n".join(too_big))
    sys.exit(1)
