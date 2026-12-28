"""ngrok-go(v2)를 gomobile로 안드로이드 라이브러리(AAR)로 묶어 앱에 담을 조각을 만든다(기획서 NG-FR-1·2·3·61).

  python -I tunnel/native/build_ngrok.py                  # 폰(arm64-v8a)
  python -I tunnel/native/build_ngrok.py --abi x86_64     # PC 에뮬레이터용
  python -I tunnel/native/build_ngrok.py --licenses-only  # 라이선스 모음만 다시(Go·NDK는 필요, 빌드는 안 함)

⛔ ngrok의 완성된 실행 파일은 앱에 넣지 않는다(NG-FR-6): 여기서 만드는 것은 우리 Go 껍데기(tunnel/native/ngrokshell)와
공식 라이브러리 ngrok-go를 한 덩어리 .so로 묶은 것이다.

필요한 것: Go(아래 GO_VERSION과 같은 판), Android NDK(NDK_VERSION과 같은 판), 인터넷(Go 모듈·gomobile 내려받기).
  Go  : --go <go 실행 파일> 또는 PATH
  NDK : --ndk <폴더> 또는 ANDROID_NDK_HOME, 없으면 $ANDROID_HOME/ndk/<NDK_VERSION>
결과(저장소에 넣지 않음, tunnel/.gitignore):
  tunnel/jni-built-ngrok/device/arm64-v8a/libgojni.so       (release·debug에 담김)
  tunnel/jni-built-ngrok/emulator/x86_64/libgojni.so        (debug에만 담김)
  tunnel/jni-built-ngrok/libs/ngrokshell.jar                (자바 쪽 껍데기)
  tunnel/jni-built-ngrok/assets/licenses/ngrok/ (실제로 묶인 모듈의 라이선스·NOTICE, 손으로 쓰지 않음. 늘 arm64 기준)
기록(저장소에 넣음): tunnel/native/ngrok.lock — ngrok-go 판·Go·NDK·gomobile 판·SHA-256. release 빌드가 담을 파일을 이 기록과 대조한다.
AAR은 jni-built(cloudflared 대조가 다른 파일을 막는다)와 다른 폴더에 둔다.
"""
import argparse
import hashlib
import os
import pathlib
import platform
import re
import shutil
import subprocess
import sys
import zipfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))   # -I로 돌려도 옆 파일을 찾게
import license_files  # noqa: E402

NGROK_GO = "v2.6.0"                                   # golang.ngrok.com/ngrok/v2 (MIT, 2026-11-12)
GO_VERSION = "1.27.4"                                 # cloudflared와 같은 판(1.27.3 아래는 인증서 경고 CVE-2026-111943)
NDK_VERSION = "28.2.13676358"                         # r28c
API = 30                                              # :tunnel minSdk
MOBILE = "v0.0.0-20261210021432-8278c22f72ca"         # golang.org/x/mobile (go.mod와 같아야 한다)
# abi -> (gomobile 대상, 결과 폴더)
ABIS = {"arm64-v8a": ("android/arm64", "device"), "x86_64": ("android/amd64", "emulator")}

TUNNEL = pathlib.Path(__file__).resolve().parent.parent
MODULE = TUNNEL / "native" / "ngrokshell"
WORK = TUNNEL / "jni-work"
OUT = TUNNEL / "jni-built-ngrok"
LOCK = TUNNEL / "native" / "ngrok.lock"


def run(args, **kw):
    print("+", " ".join(str(a) for a in args), flush=True)
    subprocess.run([str(a) for a in args], check=True, **kw)


def output(args, **kw) -> str:
    return subprocess.run([str(a) for a in args], check=True, capture_output=True, text=True, encoding="utf-8", **kw).stdout.strip()


def find_go(given):
    go = given or shutil.which("go")
    if not go:
        sys.exit(f"Go가 없습니다. Go {GO_VERSION}을 설치하거나 --go로 알려 주세요 (https://go.dev/dl/).")
    got = output([go, "env", "GOVERSION"], env=dict(os.environ, GOTOOLCHAIN="local"))
    if got != f"go{GO_VERSION}":
        sys.exit(f"Go 판이 다릅니다: 필요 go{GO_VERSION}, 실제 {got}")
    return go


def ndk_version(ndk: pathlib.Path) -> str:
    for line in (ndk / "source.properties").read_text(encoding="utf-8").splitlines():
        if line.startswith("Pkg.Revision"):
            return line.split("=", 1)[1].strip()
    return "0"


def find_ndk(given) -> pathlib.Path:
    candidate = given or os.environ.get("ANDROID_NDK_HOME")
    if candidate:
        ndk = pathlib.Path(candidate)
    else:
        sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or ""
        ndk = pathlib.Path(sdk, "ndk", NDK_VERSION)
    if not (ndk / "source.properties").is_file():
        sys.exit(f"Android NDK {NDK_VERSION}가 없습니다: sdkmanager \"ndk;{NDK_VERSION}\" 로 설치하거나 --ndk로 알려 주세요.")
    if ndk_version(ndk) != NDK_VERSION:
        sys.exit(f"NDK 판이 다릅니다: 필요 {NDK_VERSION}, 실제 {ndk_version(ndk)}")
    return ndk


def check_module_pins() -> None:
    """go.mod의 판이 이 스크립트의 고정 값과 같은지(판을 올리고 한쪽만 고친 경우를 막는다)."""
    mod = (MODULE / "go.mod").read_text(encoding="utf-8")
    for path, want in (("golang.ngrok.com/ngrok/v2", NGROK_GO), ("golang.org/x/mobile", MOBILE)):
        m = re.search(rf"(?m)^\s*(?:require\s+)?{re.escape(path)}\s+(\S+)", mod)
        if not m or m.group(1) != want:
            sys.exit(f"go.mod의 {path}({m.group(1) if m else '없음'})가 스크립트의 고정 값({want})과 다릅니다.")
    if f"go {GO_VERSION}" not in mod:
        sys.exit(f"go.mod의 go 줄이 {GO_VERSION}이 아닙니다.")


def toolenv(go, ndk: pathlib.Path) -> dict:
    gobin = WORK / "gobin"
    host = {k: v for k, v in os.environ.items()
            if k.upper() not in ("CGO_CFLAGS", "CGO_CPPFLAGS", "CGO_CXXFLAGS", "CGO_FFLAGS", "CGO_LDFLAGS", "GOEXPERIMENT", "GOAMD64", "GOARM64")}
    path = os.pathsep.join([str(gobin), str(pathlib.Path(go).parent), host.get("PATH", "")])
    return dict(host, GOTOOLCHAIN="local", GOFLAGS="", GOWORK="off", GOFIPS140="off", GOBIN=str(gobin),
                ANDROID_NDK_HOME=str(ndk), PATH=path)


def ensure_gomobile(go, env: dict) -> None:
    gobin = WORK / "gobin"
    gobin.mkdir(parents=True, exist_ok=True)
    exe = ".exe" if platform.system() == "Windows" else ""
    if not (gobin / f"gomobile{exe}").is_file() or not (gobin / f"gobind{exe}").is_file():
        run([go, "install", f"golang.org/x/mobile/cmd/gomobile@{MOBILE}", f"golang.org/x/mobile/cmd/gobind@{MOBILE}"], cwd=MODULE, env=env)


def sha256(p: pathlib.Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def build(abi: str, go, ndk: pathlib.Path) -> dict:
    target, folder = ABIS[abi]
    check_module_pins()
    env = toolenv(go, ndk)
    ensure_gomobile(go, env)
    aar = WORK / f"ngrokshell-{abi}.aar"
    ldflags = "-s -w -buildid= -extldflags=-Wl,-z,max-page-size=16384"        # 16KB 쪽 크기 기기에서도 뜨도록 정렬
    exe = ".exe" if platform.system() == "Windows" else ""
    run([WORK / "gobin" / f"gomobile{exe}", "bind", f"-target={target}", f"-androidapi={API}", "-trimpath", f"-ldflags={ldflags}", "-o", aar, "."],
        cwd=MODULE, env=env)
    out_so = OUT / folder / abi / "libgojni.so"
    out_jar = OUT / "libs" / "ngrokshell.jar"
    out_so.parent.mkdir(parents=True, exist_ok=True)
    out_jar.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(aar) as z:
        out_so.write_bytes(z.read(f"jni/{abi}/libgojni.so"))
        out_jar.write_bytes(z.read("classes.jar"))
    bundle = licenses(go, env)
    print(f"{out_so}\n  크기 {out_so.stat().st_size}\n  sha256 {sha256(out_so)}")
    return {"ngrok_go": NGROK_GO, "go": GO_VERSION, "ndk": ndk_version(ndk), "api": str(API), "mobile": MOBILE,
            f"sha256.{abi}": sha256(out_so), "sha256.jar": sha256(out_jar), "sha256.licenses": bundle}


def licenses(go, env: dict) -> str:
    """실제 빌드에 들어가는 모듈의 라이선스 글을 모으고 묶음의 SHA-256을 돌려준다. 목록은 배포하는 arm64 기준 하나(에뮬레이터 빌드도 같은 것)."""
    e = dict(env, GOOS="android", GOARCH="arm64", CGO_ENABLED="1")
    mods = license_files.go_modules(go, e, MODULE, ".")
    mods.pop("errandy.local/ngrokshell", None)
    # gomobile의 Java·Go 쪽 연결 코드(x/mobile)도 결과물에 들어 있으므로 목록에 있어야 한다
    if "golang.org/x/mobile" not in mods:
        root = pathlib.Path(output([go, "list", "-m", "-f", "{{.Dir}}", "golang.org/x/mobile"], cwd=MODULE, env=env))
        mods["golang.org/x/mobile"] = (MOBILE, root, set(license_files.files_in(root)))
    entries = [license_files.go_entry(go, env, GO_VERSION)] + license_files.entries_from(mods)
    (OUT / "assets" / "licenses" / "ngrok-licenses.txt").unlink(missing_ok=True)   # 옛 꼴
    return license_files.write(OUT / "assets" / "licenses" / "ngrok", entries)


def record(entries: dict, update: bool) -> None:
    lock = {}
    if LOCK.is_file():
        for line in LOCK.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.startswith("#"):
                k, v = line.split("=", 1)
                lock[k] = v
    fixed = ("ngrok_go", "go", "ndk", "api", "mobile")
    differ = {k: (lock[k], v) for k, v in entries.items() if k in lock and lock[k] != v}
    if differ and not update:
        for k, (old, new) in differ.items():
            print(f"기록과 다름 {k}: 기록 {old} / 이번 {new}")
        sys.exit("기록(ngrok.lock)을 고치지 않았습니다. 판을 올린 것이 맞으면 --update-lock으로 다시.")
    if any(k in differ for k in fixed):
        lock = {}
    lock.update(entries)
    head = "# ngrok 통로 빌드 기록 — tunnel/native/build_ngrok.py가 쓰고 release 빌드가 대조한다.\n"
    LOCK.write_text(head + "".join(f"{k}={v}\n" for k, v in lock.items()), encoding="utf-8", newline="\n")


def main() -> None:
    p = argparse.ArgumentParser(description="ngrok-go 안드로이드 빌드(gomobile)")
    p.add_argument("--abi", choices=sorted(ABIS), default="arm64-v8a")
    p.add_argument("--go")
    p.add_argument("--ndk")
    p.add_argument("--licenses-only", action="store_true")
    p.add_argument("--update-lock", action="store_true")
    a = p.parse_args()
    go, ndk = find_go(a.go), find_ndk(a.ndk)
    if a.licenses_only:
        check_module_pins()
        record({"sha256.licenses": licenses(go, toolenv(go, ndk))}, a.update_lock)
        return
    record(build(a.abi, go, ndk), a.update_lock)


if __name__ == "__main__":
    main()
