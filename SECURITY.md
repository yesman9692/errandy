# Security Policy

[한국어는 아래](#보안-정책)

Errandy can control a phone, so security reports are very welcome.

## Supported versions

Only the latest release receives fixes.

## Reporting a vulnerability

Please report privately through GitHub: open the **Security** tab of this repository and choose
**[Report a vulnerability](https://github.com/yesman9692/errandy/security/advisories/new)**.
Please do **not** open a public issue for a vulnerability. Include:

- the app version, Android version and phone model
- the connection method (ngrok, Cloudflare, same Wi-Fi, other)
- steps to reproduce, using test data only
- what an attacker would need, and what they would get

Do not send access tokens, ngrok keys, verification codes, account numbers or screenshots with
personal data. If a token leaked, disconnect the device in the app first.

Errandy is maintained by one person in their spare time, so we cannot promise a response time.
Please allow time for a fix before you publish details.

## What we consider a vulnerability

- A payment, message, post, deletion, install or call that Claude correctly reported to the
  phone, but that went out without the approval your settings require
- Reading or operating a blocked app
  (seeing its name is expected; helper screens such as file and photo pickers are not blocked
  while you leave them on)
- Acting after the emergency stop, or Claude releasing the stop
- Claude loosening safety settings without your authentication
- Connecting without the on-phone approval, or using a disconnected token
- Verification codes, tokens or other secrets appearing where they should be masked

Claude misreading a screen, or being fooled by text on it, is a
[known limitation](docs/limitations.md). New ways to exploit it are still useful to hear about.

Please test only on your own devices and accounts.

---

## 보안 정책

Errandy는 폰을 조작할 수 있는 앱이라 보안 제보를 환영합니다.

**지원하는 판**: 가장 최신 판만 고칩니다.

**제보 방법**: 이 저장소의 **Security** 탭에서
**[Report a vulnerability](https://github.com/yesman9692/errandy/security/advisories/new)**를 눌러
비공개로 알려 주세요. 취약점은 공개 이슈로 올리지 말아 주세요. 앱 판, 안드로이드 판, 기종, 연결 방식,
시험용 자료로 한 재현 순서, 공격자에게 필요한 조건과 얻는 것을 적어 주시면 됩니다. 토큰, ngrok 열쇠,
인증번호, 계좌번호, 개인 정보가 담긴 화면은 보내지 말아 주세요. 토큰이 샜다면 먼저 앱에서 연결을 끊어 주세요.

한 사람이 틈틈이 만드는 앱이라 답변 시한을 약속드리기 어렵습니다. 자세한 내용은 고친 뒤에 공개해 주세요.

**취약점으로 보는 것**
- Claude가 제대로 알렸는데도, 설정한 승인 없이 결제·메시지·게시·삭제·설치·전화가 나감
- 막아 둔 앱을 읽거나 조작함 (이름이 보이는 것은 정해 둔 동작입니다. 파일·사진 고르기 같은 보조 화면은 켜 둔 동안 막은 앱이 아닙니다)
- 긴급 정지 뒤에 움직이거나, Claude가 정지를 풂
- 본인 인증 없이 Claude가 안전 설정을 느슨하게 바꿈
- 폰의 승인 없이 연결되거나, 끊은 토큰으로 접속됨
- 가려야 할 인증번호·토큰 등이 드러남

Claude가 화면을 잘못 보거나 화면 글에 속는 것은 [알려진 한계](docs/limitations.ko.md)입니다. 다만 이를 악용하는 새로운
방법은 알려 주시면 도움이 됩니다. 시험은 본인의 기기와 계정에서만 해 주세요.
