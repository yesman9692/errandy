"""cloudflared를 원본 태그에서 안드로이드용(GOOS=android, cgo, NDK)으로 직접 빌드한다(설계서 3.4).

  python -I tunnel/native/build_cloudflared.py                 # 폰(arm64-v8a)
  python -I tunnel/native/build_cloudflared.py --abi x86_64    # PC 에뮬레이터용
  python -I tunnel/native/build_cloudflared.py --fetch-only    # 원본만 받아 커밋 고정 확인(Go·NDK 불필요)

왜 직접 빌드하나: 공식 linux 판은 안드로이드에 /etc/resolv.conf가 없어 DNS가 실패한다(M0 S4). GOOS=android·cgo로
빌드하면 시스템 libc(bionic)의 해석기를 쓴다.

필요한 것: git, Go(아래 GO_VERSION과 같은 판), Android NDK(아래 NDK_VERSION과 같은 판).
  Go  : --go <go 실행 파일> 또는 PATH
  NDK : --ndk <폴더> 또는 ANDROID_NDK_HOME, 없으면 $ANDROID_HOME/ndk/<NDK_VERSION>
결과(저장소에 넣지 않음, tunnel/.gitignore):
  tunnel/jni-built/device/arm64-v8a/libcloudflared.so     (release·debug에 담김)
  tunnel/jni-built/emulator/x86_64/libcloudflared.so      (debug에만 담김)
  tunnel/jni-built/assets/licenses/cloudflared/ (묶인 모듈의 라이선스·NOTICE, 늘 arm64 기준)
  python -I tunnel/native/build_cloudflared.py --licenses-only   # 라이선스 모음만 다시(Go·NDK는 필요, 빌드는 안 함)
기록(저장소에 넣음): tunnel/native/cloudflared.lock — 판·커밋·Go·NDK·SHA-256.
  없는 항목은 새로 적고, 적힌 값과 다르면 알리고 1로 끝난다(--update-lock이면 고쳐 적음).
  release 빌드는 담을 파일을 이 기록과 대조한다(tunnel/build.gradle.kts).
고정하는 것: 원본 커밋(태그가 움직이면 멈춤), Go 판, 빌드 시각(= 커밋 시각), -trimpath.
Go 의존 모듈은 원본의 go.sum으로 검사된다(-mod=readonly). 판을 올리면 TAG·COMMIT·GO_VERSION을 함께 바꾼다.
"""
import argparse
import hashlib
import os
import pathlib
import platform
import shutil
import subprocess
import sys

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))   # -I로 돌려도 옆 파일을 찾게
import license_files  # noqa: E402

REPO = "https://github.com/cloudflare/cloudflared"
TAG = "2026.12.1"                                          # M0 S4에서 돌려 본 판
COMMIT = "95a2e917c062e198555acd6c3f541636cbf0010a"        # 태그가 가리키는 커밋
GO_VERSION = "1.27.4"                                      # 그 커밋 go.mod의 go 줄
NDK_VERSION = "28.2.13676358"                             # r28c
API = 30                                                   # :tunnel minSdk
# abi -> (GOARCH, NDK 대상, jni-built 아래 폴더)
ABIS = {"arm64-v8a": ("arm64", "aarch64-linux-android", "device"),
        "x86_64": ("amd64", "x86_64-linux-android", "emulator")}

TUNNEL = pathlib.Path(__file__).resolve().parent.parent
SRC = TUNNEL / "jni-work" / f"cloudflared-{TAG}"
OUT = TUNNEL / "jni-built"
LOCK = TUNNEL / "native" / "cloudflared.lock"


def run(args, **kw):
    print("+", " ".join(str(a) for a in args), flush=True)
    subprocess.run([str(a) for a in args], check=True, **kw)


def output(args, **kw) -> str:
    return subprocess.run([str(a) for a in args], check=True, capture_output=True, text=True, **kw).stdout.strip()


def fetch_source() -> None:
    if not (SRC / ".git").is_dir():
        SRC.parent.mkdir(parents=True, exist_ok=True)
        run(["git", "-c", "core.autocrlf=false", "-c", "advice.detachedHead=false",
             "clone", "--depth", "1", "--branch", TAG, REPO, SRC])
    head = output(["git", "-C", SRC, "rev-parse", "HEAD"])
    if head != COMMIT:
        sys.exit(f"원본 커밋 불일치({SRC}): 기대 {COMMIT}, 실제 {head}")
    if output(["git", "-C", SRC, "status", "--porcelain", "--ignored"]):   # 무시 목록 파일도 빌드에 섞일 수 있다
        sys.exit(f"원본 폴더가 고쳐져 있습니다. 지우고 다시 받으세요: {SRC}")
    print(f"원본 확인: {TAG} = {COMMIT}")


def find_go(given):
    go = given or shutil.which("go")
    if not go:
        sys.exit(f"Go가 없습니다. Go {GO_VERSION}을 설치하거나 --go로 알려 주세요 (https://go.dev/dl/).")
    env = dict(os.environ, GOTOOLCHAIN="local")            # 몰래 다른 판을 내려받지 않게
    got = output([go, "env", "GOVERSION"], env=env)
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


def clang(ndk: pathlib.Path) -> pathlib.Path:
    host = {"Windows": "windows-x86_64", "Linux": "linux-x86_64", "Darwin": "darwin-x86_64"}[platform.system()]
    exe = "clang.exe" if platform.system() == "Windows" else "clang"
    path = ndk / "toolchains" / "llvm" / "prebuilt" / host / "bin" / exe
    if not path.is_file():
        sys.exit(f"clang이 없습니다: {path}")
    return path


def build_env(goarch: str, triple: str, ndk: pathlib.Path) -> dict:
    # 호스트에 남아 있는 컴파일 옵션이 결과물에 섞이지 않게 지운다.
    host = {k: v for k, v in os.environ.items()
            if k.upper() not in ("CGO_CFLAGS", "CGO_CPPFLAGS", "CGO_CXXFLAGS", "CGO_FFLAGS", "CGO_LDFLAGS",
                                 "GOEXPERIMENT", "GOAMD64", "GOARM64")}
    return dict(
        host,
        GOENV="off",
        GOOS="android", GOARCH=goarch, CGO_ENABLED="1",
        CC=f'"{clang(ndk)}" --target={triple}{API}',
        GOTOOLCHAIN="local", GOFLAGS="", GOFIPS140="off", GOWORK="off",
    )


def licenses(go, ndk: pathlib.Path) -> str:
    """실행 파일에 묶이는 모듈의 라이선스 글을 모으고 묶음의 SHA-256을 돌려준다. 목록은 배포하는 arm64 기준 하나."""
    goarch, triple, _ = ABIS["arm64-v8a"]
    env = build_env(goarch, triple, ndk)
    mods = license_files.go_modules(go, env, SRC, "./cmd/cloudflared", ("-mod=readonly",))
    own = mods.pop("github.com/cloudflare/cloudflared", None)
    if own is None:
        sys.exit("go list에 cloudflared 자신이 없습니다.")
    mods_entries = license_files.entries_from(mods)
    own_entries = license_files.entries_from({"cloudflared": (TAG, own[1], own[2])})
    entries = own_entries + [license_files.go_entry(go, env, GO_VERSION)] + mods_entries
    (OUT / "assets" / "licenses" / "cloudflared-LICENSE.txt").unlink(missing_ok=True)   # 옛 꼴
    return license_files.write(OUT / "assets" / "licenses" / "cloudflared", entries)


def build(abi: str, go, ndk: pathlib.Path) -> dict:
    goarch, triple, folder = ABIS[abi]
    date = output(["git", "-C", SRC, "log", "-1", "--format=%cd", "--date=format-local:%Y-%m-%dT%H:%M UTC"],
                  env=dict(os.environ, TZ="UTC"))
    out = OUT / folder / abi / "libcloudflared.so"
    out.parent.mkdir(parents=True, exist_ok=True)
    env = build_env(goarch, triple, ndk)
    # 16KB 쪽 크기 기기에서도 뜨도록 정렬(max-page-size).
    ldflags = (f'-s -w -buildid= -X main.Version={TAG} -X "main.BuildTime={date}" '
               "-extldflags=-Wl,-z,max-page-size=16384")
    run([go, "build", "-mod=readonly", "-trimpath", "-buildvcs=false",
         f"-ldflags={ldflags}", "-o", out, "./cmd/cloudflared"], cwd=SRC, env=env)

    bundle = licenses(go, ndk)
    digest = hashlib.sha256(out.read_bytes()).hexdigest()
    print(f"{out}\n  크기 {out.stat().st_size}\n  sha256 {digest}")
    return {
        "version": TAG, "commit": COMMIT, "go": GO_VERSION, "ndk": ndk_version(ndk), "api": str(API),
        f"sha256.{abi}": digest,
        "sha256.licenses": bundle,
    }


def record(entries: dict, update: bool) -> None:
    lock = {}
    if LOCK.is_file():
        for line in LOCK.read_text(encoding="utf-8").splitlines():
            if "=" in line and not line.startswith("#"):
                k, v = line.split("=", 1)
                lock[k] = v
    differ = {k: (lock[k], v) for k, v in entries.items() if k in lock and lock[k] != v}
    if differ and not update:
        for k, (old, new) in differ.items():
            print(f"기록과 다름 {k}: 기록 {old} / 이번 {new}")
        sys.exit("기록(cloudflared.lock)을 고치지 않았습니다. 판을 올린 것이 맞으면 --update-lock으로 다시.")
    if any(k in differ for k in ("version", "commit", "go", "ndk", "api")):
        lock = {}                                          # 도구·원본이 바뀌면 다른 ABI의 옛 해시는 버린다
    lock.update(entries)
    head = "# cloudflared 빌드 기록 — tunnel/native/build_cloudflared.py가 쓰고 release 빌드가 대조한다.\n"
    LOCK.write_text(head + "".join(f"{k}={v}\n" for k, v in lock.items()), encoding="utf-8", newline="\n")


def main() -> None:
    p = argparse.ArgumentParser(description="cloudflared 안드로이드 빌드")
    p.add_argument("--abi", choices=sorted(ABIS), default="arm64-v8a")
    p.add_argument("--go")
    p.add_argument("--ndk")
    p.add_argument("--fetch-only", action="store_true")
    p.add_argument("--licenses-only", action="store_true")
    p.add_argument("--update-lock", action="store_true")
    a = p.parse_args()
    if a.fetch_only:
        fetch_source()
        return
    go, ndk = find_go(a.go), find_ndk(a.ndk)               # 도구가 없으면 내려받기 전에 멈춘다
    fetch_source()
    if a.licenses_only:
        record({"sha256.licenses": licenses(go, ndk)}, a.update_lock)
        return
    record(build(a.abi, go, ndk), a.update_lock)


if __name__ == "__main__":
    main()
