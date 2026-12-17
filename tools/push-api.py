#!/usr/bin/env python3
"""Pusht einen lokalen Branch per GitHub Git-Data-API über einen lokalen GitHub-Proxy.

Kein git-Credential, kein SSH, kein gh login. Der Proxy hängt den Token an.
Die Commits behalten ihre SHA, wenn Tree, Eltern, Autor, Zeit und Text gleich bleiben.

Aufruf (im Repo-Ordner):
  python3 tools/push-api.py <owner/repo> <branch> [--neu]

  Fehlt der Branch auf GitHub, wird er von main aus angelegt.
  --neu   Repo ist auf GitHub leer: legt den Startpunkt über die Contents-API an
          und setzt den Branch danach auf den lokalen Stand (einmalig, force).
"""
import base64
import json
import os
import subprocess
import sys
import urllib.error
import urllib.request
from datetime import datetime, timedelta, timezone

PROXY = os.environ.get("TOKEN_PROXY_URL", "http://127.0.0.1:8700/github")
# Standardwerte passen zum lokalen Proxy des Inhabers. Adresse und Secret-Datei sind austauschbar.
SECRET_FILE = os.path.expanduser("~/.config/token-proxy/secret")


def api(methode, pfad, daten=None):
    with open(SECRET_FILE) as f:
        secret = f.read().strip()
    req = urllib.request.Request(
        PROXY + pfad,
        method=methode,
        data=None if daten is None else json.dumps(daten).encode(),
        headers={
            "X-Token-Proxy-Secret": secret,
            "Accept": "application/vnd.github+json",
            "Content-Type": "application/json",
        },
    )
    try:
        with urllib.request.urlopen(req, timeout=120) as r:
            text = r.read().decode()
            return r.status, (json.loads(text) if text else {})
    except urllib.error.HTTPError as e:
        text = e.read().decode()
        try:
            return e.code, json.loads(text)
        except ValueError:
            return e.code, {"message": text}


def git(*args, roh=False):
    out = subprocess.run(["git", *args], check=True, capture_output=True).stdout
    return out if roh else out.decode()


def commit_lesen(sha):
    roh = git("cat-file", "commit", sha, roh=True).decode()
    kopf, _, nachricht = roh.partition("\n\n")
    eltern, autor, committer, tree = [], None, None, None
    for zeile in kopf.split("\n"):
        if zeile.startswith("tree "):
            tree = zeile[5:]
        elif zeile.startswith("parent "):
            eltern.append(zeile[7:])
        elif zeile.startswith("author "):
            autor = person(zeile[7:])
        elif zeile.startswith("committer "):
            committer = person(zeile[10:])
    return tree, eltern, autor, committer, nachricht


def person(text):
    name_mail, zeit, zone = text.rsplit(" ", 2)
    name, mail = name_mail.rsplit(" <", 1)
    vorz = 1 if zone[0] == "+" else -1
    delta = timedelta(hours=int(zone[1:3]), minutes=int(zone[3:5])) * vorz
    dt = datetime.fromtimestamp(int(zeit), timezone(delta))
    return {"name": name, "email": mail.rstrip(">"), "date": dt.isoformat()}


def blobs_hochladen(repo, commit, hochgeladen):
    eintraege = []
    roh = git("ls-tree", "-r", "-z", commit, roh=True)
    for zeile in roh.split(b"\0"):
        if not zeile:
            continue
        meta, pfad = zeile.split(b"\t", 1)
        modus, typ, sha = meta.decode().split()
        if typ != "blob":
            sys.exit(f"Nicht unterstützter Eintrag {typ} bei {pfad!r}")
        if sha not in hochgeladen:
            inhalt = git("cat-file", "blob", sha, roh=True)
            status, antwort = api(
                "POST",
                f"/repos/{repo}/git/blobs",
                {"content": base64.b64encode(inhalt).decode(), "encoding": "base64"},
            )
            if status != 201 or antwort["sha"] != sha:
                sys.exit(f"Blob {sha} ({pfad!r}) fehlgeschlagen: {status} {antwort}")
            hochgeladen.add(sha)
        eintraege.append({"path": pfad.decode(), "mode": modus, "type": "blob", "sha": sha})
    return eintraege


def main():
    args = [a for a in sys.argv[1:] if not a.startswith("--")]
    neu = "--neu" in sys.argv
    if len(args) != 2:
        sys.exit(__doc__)
    repo, branch = args
    lokal = git("rev-parse", branch).strip()

    status, ref = api("GET", f"/repos/{repo}/git/ref/heads/{branch}")
    remote = ref["object"]["sha"] if status == 200 else None
    neuer_branch = False

    if neu:
        if remote is None:
            status, antwort = api(
                "PUT",
                f"/repos/{repo}/contents/.openmail-start",
                {"message": "Startpunkt", "content": base64.b64encode(b"start\n").decode(), "branch": branch},
            )
            if status not in (200, 201):
                sys.exit(f"Startpunkt fehlgeschlagen: {status} {antwort}")
        remote = None  # Verlauf komplett neu aufbauen
        bekannt = set()
    else:
        neuer_branch = remote is None
        if neuer_branch:
            # Neuer Branch: Basis ist main auf GitHub.
            status, mref = api("GET", f"/repos/{repo}/git/ref/heads/main")
            if status != 200:
                sys.exit("Branch fehlt auf GitHub und main auch. Mit --neu einmalig anlegen.")
            remote = mref["object"]["sha"]
        lokal_bekannt = subprocess.run(["git", "cat-file", "-e", remote], capture_output=True).returncode == 0
        if not lokal_bekannt:
            sys.exit(f"Remote-Stand {remote} fehlt lokal. Erst `git fetch` über anonymes HTTPS (öffentliches Repo) oder Verlauf klären.")
        bekannt = set(git("rev-list", remote).split())

    offen = [c for c in git("rev-list", "--reverse", "--topo-order", lokal).split() if c not in bekannt]
    if not offen:
        print("Nichts zu pushen.")
        return
    print(f"{len(offen)} Commit(s) zu pushen.")

    zuordnung = {}  # lokale SHA -> SHA auf GitHub
    # Blobs, die der Remote-Stand schon enthält, nicht erneut hochladen.
    hochgeladen = set()
    if remote is not None:
        for zeile in git("ls-tree", "-r", remote).splitlines():
            hochgeladen.add(zeile.split()[2])
    for commit in offen:
        tree, eltern, autor, committer, nachricht = commit_lesen(commit)
        eintraege = blobs_hochladen(repo, commit, hochgeladen)
        status, t = api("POST", f"/repos/{repo}/git/trees", {"tree": eintraege})
        if status != 201:
            sys.exit(f"Tree fehlgeschlagen: {status} {t}")
        if t["sha"] != tree:
            print(f"  Hinweis: Tree-SHA weicht ab ({t['sha']} statt {tree})")
        eltern_remote = [zuordnung.get(p, p) for p in eltern]
        status, c = api(
            "POST",
            f"/repos/{repo}/git/commits",
            {"message": nachricht, "tree": t["sha"], "parents": eltern_remote, "author": autor, "committer": committer},
        )
        if status != 201:
            sys.exit(f"Commit {commit} fehlgeschlagen: {status} {c}")
        zuordnung[commit] = c["sha"]
        gleich = "gleiche SHA" if c["sha"] == commit else f"neue SHA {c['sha'][:10]}"
        print(f"  {commit[:10]} -> {gleich}: {nachricht.splitlines()[0][:70]}")

    ziel = zuordnung[lokal]
    if not neu and neuer_branch:
        status, antwort = api("POST", f"/repos/{repo}/git/refs", {"ref": f"refs/heads/{branch}", "sha": ziel})
    else:
        status, antwort = api(
            "PATCH", f"/repos/{repo}/git/refs/heads/{branch}", {"sha": ziel, "force": neu}
        )
    if status not in (200, 201):
        sys.exit(f"Ref-Update fehlgeschlagen: {status} {antwort}")
    print(f"{branch} auf GitHub = {ziel}")


if __name__ == "__main__":
    main()
