"""진짜 ngrok 계정 시험 도우미(기획서 6.2) — 개발판 harness(NgrokLiveActivity)를 adb로 다룬다. 에뮬레이터 전용: 항상 -s <시리얼>을 붙인다.

  python -I tunnel/native/live_test.py token-in         # ngrok.yml에서 토큰 한 줄만 읽어 표준 입력으로 앱 전용 파일에 넣는다(값은 어디에도 안 찍는다)
  python -I tunnel/native/live_test.py start|stop|status|clear
  python -I tunnel/native/live_test.py state            # 앱 전용 파일 live_state 한 줄
  python -I tunnel/native/live_test.py reach           # 공개 주소로: 머리말 없이 401·있으면 200, 경고 페이지(브라우저 GET에만)
  python -I tunnel/native/live_test.py wipe            # 끝낼 때 꼭: 앱의 토큰 지우기(clear) + 앱 전용 파일 live_in 삭제. token-in만 하고 start 없이 끝나도 이걸로 남은 토큰 파일을 지운다
  python -I tunnel/native/live_test.py leak             # 토큰 글자가 logcat·앱 파일 목록에 몇 번 나오는지(건수만)

토큰·주소 값은 출력·로그·파일에 남기지 않는다(주소는 메모리에서만 쓰고 "있음/없음"만 적는다). ngrok.yml은 읽기만 한다.
"""
import os
import pathlib
import re
import shutil
import subprocess
import sys
import time
import urllib.error
import urllib.request

def _find_adb() -> str:
    """ADB 환경 변수 → PATH → ANDROID_SDK_ROOT/ANDROID_HOME 순으로 찾는다(개인 경로 기본값 없음)."""
    if os.environ.get("ADB"):
        return os.environ["ADB"]
    found = shutil.which("adb")
    if found:
        return found
    for var in ("ANDROID_SDK_ROOT", "ANDROID_HOME"):
        root = os.environ.get(var)
        if root:
            for name in ("adb.exe", "adb"):
                c = pathlib.Path(root) / "platform-tools" / name
                if c.exists():
                    return str(c)
    sys.exit("adb를 못 찾음 — PATH에 넣거나 ADB·ANDROID_SDK_ROOT 환경 변수를 지정하세요")


ADB = _find_adb()
SERIAL = os.environ.get("SERIAL", "emulator-5554")
PKG = "io.github.yesman9692.errandy"
ACT = f"{PKG}/{PKG}.app.NgrokLiveActivity"


def adb(*args, stdin=None, check=True):
    return subprocess.run([ADB, "-s", SERIAL, *args], input=stdin, capture_output=True, check=check)


def read_token() -> bytes:
    # NGROK_CONFIG(파일 경로) → Windows %LOCALAPPDATA% → macOS → XDG/리눅스 순
    if os.environ.get("NGROK_CONFIG"):
        p = pathlib.Path(os.environ["NGROK_CONFIG"])
    elif os.environ.get("LOCALAPPDATA"):
        p = pathlib.Path(os.environ["LOCALAPPDATA"]) / "ngrok" / "ngrok.yml"
    else:
        home = pathlib.Path.home()
        mac = home / "Library" / "Application Support" / "ngrok" / "ngrok.yml"
        p = mac if mac.exists() else pathlib.Path(os.environ.get("XDG_CONFIG_HOME", home / ".config")) / "ngrok" / "ngrok.yml"
    text = p.read_text(encoding="utf-8", errors="replace")
    m = re.search(r"(?m)^\s*authtoken:\s*['\"]?([^\s'\"#]+)", text)
    if not m:
        sys.exit("ngrok.yml에서 authtoken 줄을 못 찾음")
    return m.group(1).encode()


def cmd(name):
    adb("shell", "am", "start", "-n", ACT, "--es", "cmd", name)


def run_as_cat(path) -> str:
    r = adb("shell", "run-as", PKG, "cat", path, check=False)
    return r.stdout.decode("utf-8", errors="replace").strip() if r.returncode == 0 else ""


def public_url() -> str:
    return run_as_cat("files/live_url")


def reach():
    url = public_url()
    print("주소 있음" if url else "주소 없음")
    if not url:
        return
    def status(req):
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                return r.status, r.read(4096).decode("utf-8", "replace")
        except urllib.error.HTTPError as e:
            return e.code, e.read(4096).decode("utf-8", "replace")
        except Exception as e:  # noqa: BLE001
            return None, type(e).__name__
    # 사람이 아닌 요청(User-Agent 없음·API형): 경고 페이지가 끼지 않는다
    s1, b1 = status(urllib.request.Request(url + "/mcp", headers={"User-Agent": "errandy-live-test"}))
    s2, b2 = status(urllib.request.Request(url + "/mcp", headers={"User-Agent": "errandy-live-test", "Authorization": "Bearer x"}))
    print(f"머리말 없이: {s1} (기대 401) / 머리말 있으면: {s2} (기대 200)")
    # 경고 페이지(S6): 브라우저 GET에만 — GET(브라우저 UA), POST, /.well-known/
    s3, b3 = status(urllib.request.Request(url + "/", headers={"User-Agent": "Mozilla/5.0 (Windows NT 10.0) Chrome/120", "Accept": "text/html"}))
    s4, b4 = status(urllib.request.Request(url + "/mcp", data=b"{}", method="POST", headers={"User-Agent": "Mozilla/5.0 (Windows NT 10.0) Chrome/120", "Content-Type": "application/json"}))
    s5, b5 = status(urllib.request.Request(url + "/.well-known/oauth-authorization-server", headers={"User-Agent": "errandy-live-test", "Accept": "application/json"}))
    warn = lambda b: "ngrok" in b.lower() and "unauthorized" not in b.lower() and ("visit" in b.lower() or "warning" in b.lower())
    print(f"브라우저 GET: {s3} 경고페이지={'예' if warn(b3) else '아니오'} / POST: {s4} 경고페이지={'예' if warn(b4) else '아니오'} / .well-known: {s5} 경고페이지={'예' if warn(b5) else '아니오'}")


def leak():
    tok = read_token().decode()
    log = adb("logcat", "-d", check=False).stdout.decode("utf-8", errors="replace")
    files = adb("shell", "run-as", PKG, "find", ".", "-type", "f", check=False).stdout.decode("utf-8", errors="replace")
    print(f"logcat에서 토큰 글자: {log.count(tok)}건 / 앱 파일 이름 목록에서: {files.count(tok)}건")


def main():
    a = sys.argv[1] if len(sys.argv) > 1 else ""
    if a == "token-in":
        tok = read_token()
        adb("shell", "run-as", PKG, "mkdir", "-p", "files")
        # 한 덩어리 문자열로 넘긴다 — 그래야 `>`가 기기 쪽 겉 셸이 아니라 앱 권한 셸(run-as sh)에서 풀린다
        r = adb("shell", f"run-as {PKG} sh -c 'cat > files/live_in'", stdin=tok + b"\n", check=False)
        if r.returncode != 0:
            sys.exit(f"토큰 넣기 실패(코드 {r.returncode}) — 값은 출력하지 않음")
        print("토큰을 앱 전용 파일에 넣음(값 출력 안 함)")
    elif a in ("start", "stop", "status", "clear", "probe"):
        cmd(a)
    elif a == "wipe":
        adb("shell", "run-as", PKG, "rm", "-f", "files/live_in", check=False)
        cmd("clear")
        print("live_in 삭제·앱 토큰 지우기 요청함(끝나면 leak으로 확인)")
    elif a == "state":
        print(run_as_cat("files/live_state") or "(없음)")
    elif a == "reach":
        reach()
    elif a == "leak":
        leak()
    else:
        sys.exit(__doc__)


if __name__ == "__main__":
    main()
