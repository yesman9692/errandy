"""통로 실행 파일 두 개(Go)에 묶이는 모듈의 라이선스 글을 모은다(docs/spec-first-use.md 15.1·15.3).

build_ngrok.py와 build_cloudflared.py가 같이 쓴다. 손으로 쓰는 목록은 없다: 빌드와 같은 환경의 `go list -deps`에 나온 것만 담는다.
담는 꼴(assets/licenses/<묶음>/): index.tsv 한 줄 = 이름 <탭> 판 <탭> 글 파일들(쉼표). 글 파일 이름은 내용의 SHA-256이라 같은 글은 한 번만 담긴다.
"""
import hashlib
import pathlib
import shutil
import subprocess
import sys

# 파일 이름의 앞머리(대소문자 무시). 앞의 것일수록 먼저 보여 준다.
PREFIXES = ("NOTICE", "LICENSE", "LICENCE", "COPYING")

TEMPLATE = ("{{if .Module}}{{.Module.Path}}\t{{.Module.Version}}\t{{.Module.Dir}}\t"
            "{{if .Module.Replace}}{{.Module.Replace.Path}}\t{{.Module.Replace.Version}}{{else}}\t{{end}}\t{{.Dir}}{{end}}")


def _output(args, **kw) -> str:
    return subprocess.run([str(a) for a in args], check=True, capture_output=True, text=True, encoding="utf-8", **kw).stdout


def files_in(folder: pathlib.Path) -> list:
    """[folder] 바로 아래의 라이선스·NOTICE 파일(코드 파일은 뺀다)."""
    if not folder.is_dir():
        return []
    return [f for f in sorted(folder.iterdir())
            if f.is_file() and f.suffix.lower() != ".go" and f.name.upper().startswith(PREFIXES)]


def _order(f: pathlib.Path):
    return (next(i for i, p in enumerate(PREFIXES) if f.name.upper().startswith(p)), str(f))


def go_modules(go, env: dict, cwd: pathlib.Path, package: str, list_flags=()) -> dict:
    """{이름: (판, 모듈 폴더, 라이선스 파일들)} — 모듈 맨 위와, 실제로 쓴 꾸러미 폴더에서 맨 위까지의 폴더를 본다."""
    listing = _output([go, "list", *list_flags, "-deps", "-f", TEMPLATE, package], cwd=cwd, env=env)
    mods = {}
    for line in listing.splitlines():
        parts = line.split("\t")
        if len(parts) != 6 or not parts[0] or not parts[2]:
            continue
        path, version, moddir, rpath, rversion, pkgdir = parts
        name = path if not rpath or rpath == path else f"{path} → {rpath}"
        root = pathlib.Path(moddir)
        entry = mods.setdefault(name, (rversion or version, root, set()))
        d = pathlib.Path(pkgdir)
        while True:
            entry[2].update(files_in(d))
            if d == root or root not in d.parents:
                break
            d = d.parent
        entry[2].update(files_in(root))
    return mods


def go_entry(go, env: dict, version: str):
    goroot = pathlib.Path(_output([go, "env", "GOROOT"], env=env).strip())
    return ("Go (standard library and runtime)", version, [goroot / "LICENSE"])


def entries_from(mods: dict) -> list:
    """모듈 표를 (이름, 판, 파일들) 목록으로. 라이선스 파일(NOTICE 말고)이 없는 모듈이 있으면 멈춘다."""
    out, problems = [], []
    for name in sorted(mods):
        version, root, found = mods[name]
        if not any(not f.name.upper().startswith("NOTICE") for f in found):
            problems.append(f"{name}@{version}: 라이선스 파일을 못 찾음({root})")
        out.append((name, version, sorted(found, key=_order)))
    if problems:
        sys.exit("라이선스를 모르는 모듈이 있습니다(빌드를 멈춥니다):\n  " + "\n  ".join(problems))
    return out


def write(folder: pathlib.Path, entries: list) -> str:
    """[folder]를 새로 쓰고 묶음의 SHA-256을 돌려준다."""
    if folder.exists():
        shutil.rmtree(folder)
    folder.mkdir(parents=True)
    rows = []
    for name, version, files in entries:
        names = []
        for f in files:
            text = f.read_text(encoding="utf-8", errors="replace").replace("\r\n", "\n").rstrip() + "\n"
            if not text.strip():
                sys.exit(f"빈 라이선스 글: {name} {f}")
            data = text.encode("utf-8")
            n = hashlib.sha256(data).hexdigest()[:16] + ".txt"
            (folder / n).write_bytes(data)
            if n not in names:
                names.append(n)
        rows.append(f"{name}\t{version}\t{','.join(names)}\n")
    (folder / "index.tsv").write_bytes("".join(rows).encode("utf-8"))
    print(f"라이선스 모음({folder.name}): {len(rows)}개")
    return digest(folder)


def digest(folder: pathlib.Path) -> str:
    """파일 이름 순서로 (이름, 0, 내용, 0)을 이어 붙인 SHA-256. tunnel/build.gradle.kts의 대조와 같은 계산이다."""
    h = hashlib.sha256()
    for f in sorted(folder.iterdir(), key=lambda p: p.name):
        h.update(f.name.encode("utf-8") + b"\0" + f.read_bytes() + b"\0")
    return h.hexdigest()
