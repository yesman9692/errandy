# 함께 담기는 소프트웨어와 라이선스

> 1.0.0 기준입니다. 법률 검토는 받지 않았습니다. 라이선스 구분은 각 라이선스 파일과 POM(라이브러리 설명 파일)의
> 글로 판별한 것입니다. 틀린 곳이 있으면 [알려 주세요](https://github.com/yesman9692/errandy/issues).

## 결론

- **복사 의무가 센 라이선스(GPL·LGPL·AGPL·MPL)는 확인한 범위에서 없습니다.** Apache-2.0,
  MIT, BSD 계열입니다.
- **라이선스 전문과 `NOTICE`는 앱에 담겨 있습니다.** 앱 설정의 **오픈소스 라이선스**에서 볼 수 있습니다.
- MCP 코틀린 SDK는 **앱에 들어가지 않습니다**(`:mcp` 시험에서만 씀).

## 1. 앱에 들어가는 자바·코틀린 라이브러리 (main, `:app:releaseRuntimeClasspath`)

| 라이브러리 | 버전 | 라이선스 |
|---|---|---|
| Kotlin 표준 라이브러리 `kotlin-stdlib` / `kotlin-reflect` | 2.4.21 / 2.3.21 | Apache-2.0 |
| kotlinx.coroutines (core, android) | 1.11.0 | Apache-2.0 |
| kotlinx.serialization (core, json) | 1.11.0 | Apache-2.0 |
| kotlinx-io (core, bytestring) | 0.9.1 | Apache-2.0 |
| Ktor (server-core, server-cio, events, http, http-cio, io, network, serialization, utils, websockets) | 3.5.2 | Apache-2.0 |
| Typesafe Config (Ktor가 씀) | 1.4.9 | Apache-2.0 |
| AndroidX (core 1.13.1, annotation, annotation-experimental, arch.core, collection, concurrent-futures, interpolator, lifecycle, profileinstaller, startup, tracing, versionedparcelable) | 여러 판 | Apache-2.0 |
| Guava `listenablefuture` | 1.0 | Apache-2.0 (POM의 상위 정의 기준) |
| JetBrains `annotations` | 23.0.0 | Apache-2.0 |
| SLF4J `slf4j-api` | 2.0.18 | MIT (SLF4J 공개 라이선스. jar 안 `META-INF/LICENSE.txt`로 확인) |

## 2. 앱에 들어가는 실행 파일·네이티브 라이브러리

| 부품 | 버전 | 라이선스 | 들어오는 길 |
|---|---|---|---|
| cloudflared (`libcloudflared.so`) | 2026.12.1 (commit `95a2e917`) | Apache-2.0 | `tunnel/native/build_cloudflared.py`로 직접 빌드 (main) |
| Go 표준 라이브러리·런타임 | 1.27.4 | BSD-3-Clause | cloudflared·ngrok에 함께 묶임 |
| cloudflared가 쓰는 Go 모듈 | 부록 A | Apache-2.0, MIT, BSD | 위와 같음 |
| 안드로이드 시작 코드(bionic `crtbegin`·`crtend`) | NDK r28c | BSD-2-Clause, Apache-2.0 | NDK가 두 실행 파일(`libcloudflared.so`, `libgojni.so`)에 묶음 |

### ngrok 연결에 쓰는 것

| 부품 | 버전 | 라이선스 |
|---|---|---|
| ngrok-go `golang.ngrok.com/ngrok/v2` (`libgojni.so`) | v2.6.0 | MIT |
| golang.ngrok.com/muxado/v2 | v2.0.1 | MIT |
| github.com/jpillora/backoff | v1.0.0 | MIT |
| go.uber.org/multierr | v1.11.0 | MIT |
| golang.org/x/net | v0.65.0 | BSD-3-Clause |
| google.golang.org/protobuf | v1.36.11 | BSD-3-Clause |
| golang.org/x/mobile (gomobile 연결 코드) | 2026-12-10 판 | BSD-3-Clause |

빌드할 때 cloudflared와 ngrok에 실제로 묶이는 모듈마다 라이선스 파일과 `NOTICE`를 모아 앱의
`assets/licenses/`에 담습니다. ngrok 쪽 모듈에서는 `NOTICE`가 나오지 않았습니다.
NDK의 LLVM 런타임(compiler-rt, libunwind)은 LLVM 예외 조항에 따라 따로 고지하지 않습니다.

## 3. 시험·빌드에만 쓰는 것 (앱에 없음)

MCP 코틀린 SDK 0.16.0, JUnit, kotlin-test, org.json, Ktor test-host·client,
Android Gradle Plugin, Gradle wrapper(저장소에 들어 있음, Apache-2.0).

## 4. 라이선스별로 해야 할 고지

| 라이선스 | 해야 할 것 |
|---|---|
| Apache-2.0 | 라이선스 전문 동봉, 저작권 표시 유지, 원본에 `NOTICE`가 있으면 그 내용 동봉, 고친 파일은 고쳤다고 표시 |
| MIT | 저작권 줄과 허가 글 동봉 |
| BSD 2·3-Clause | 배포물 문서에 저작권 줄·조건·면책 동봉. 3-Clause는 이름을 홍보에 쓰지 않기 |

## 5. 목록을 맞추는 방법

- 자바·코틀린 라이브러리: `app/licenses/jvm.tsv`를 실제 의존 목록과 견줍니다. 다르면 배포용 빌드가 멈춥니다.
- cloudflared와 ngrok: 빌드 스크립트가 실제로 묶이는 모듈에서 자동으로 모읍니다. 손으로 적지 않습니다.
- 이 문서의 표는 손으로 맞춥니다. 앱에 담긴 목록과 다르면 앱의 목록이 맞습니다.

## 6. 이 저장소의 라이선스

Apache-2.0([LICENSE](../LICENSE)). 이름 "Errandy"와 로고의 사용 허락은 포함하지 않습니다(Apache-2.0 6조).

## 부록 A. cloudflared에 묶인 Go 모듈

arm64 실행 파일에 기록된 빌드 정보에서 뽑았고, 라이선스는 Go 모듈 원본의 파일에서
판별했습니다. NOTICE 칸은 원본에 `NOTICE` 파일이 있는지입니다.

| 모듈 | 버전 | 라이선스 | NOTICE |
|---|---|---|---|
| github.com/BurntSushi/toml | v1.2.0 | MIT |  |
| github.com/beorn7/perks | v1.0.1 | MIT |  |
| github.com/cespare/xxhash/v2 | v2.3.0 | MIT |  |
| github.com/cloudflare/backoff | v0.0.0-20240920015135-e46b80a3a7d0 | BSD-2-Clause |  |
| github.com/coreos/go-oidc/v3 | v3.17.0 | Apache-2.0 | 있음 |
| github.com/coreos/go-systemd/v22 | v22.5.0 | Apache-2.0 | 있음 |
| github.com/cpuguy83/go-md2man/v2 | v2.0.0 | MIT |  |
| github.com/facebookgo/grace | v0.0.0-20180706040059-75cf19382434 | MIT |  |
| github.com/fsnotify/fsnotify | v1.4.9 | BSD-3-Clause |  |
| github.com/getsentry/sentry-go | v0.43.0 | MIT |  |
| github.com/go-chi/chi/v5 | v5.5.0 | MIT |  |
| github.com/go-chi/cors | v1.2.1 | MIT |  |
| github.com/go-jose/go-jose/v4 | v4.1.6 | Apache-2.0 |  |
| github.com/go-logr/logr | v1.4.4 | Apache-2.0 |  |
| github.com/go-logr/stdr | v1.2.2 | Apache-2.0 |  |
| github.com/gobwas/httphead | v0.1.0 | MIT |  |
| github.com/gobwas/ws | v1.5.0 | MIT |  |
| github.com/google/gopacket | v1.1.19 | BSD-3-Clause |  |
| github.com/google/uuid | v1.6.0 | BSD-3-Clause |  |
| github.com/gorilla/websocket | v1.5.4-0.20250319132907-e064f32e3674 | BSD-2-Clause |  |
| github.com/grpc-ecosystem/grpc-gateway/v2 | v2.29.0 | BSD-3-Clause |  |
| github.com/json-iterator/go | v1.1.12 | MIT |  |
| github.com/klauspost/compress | v1.20.3 | Apache-2.0 + MIT |  |
| github.com/mattn/go-colorable | v0.1.13 | MIT |  |
| github.com/mattn/go-isatty | v0.0.20 | MIT |  |
| github.com/mitchellh/go-homedir | v1.1.0 | MIT |  |
| github.com/modern-go/concurrent | v0.0.0-20180306012644-bacd9c7ef1dd | Apache-2.0 |  |
| github.com/modern-go/reflect2 | v1.0.2 | Apache-2.0 |  |
| github.com/munnerz/goautoneg | v0.0.0-20191010083416-a7dc8b61c822 | BSD-3-Clause |  |
| github.com/pkg/errors | v0.9.1 | BSD-2-Clause |  |
| github.com/prometheus/client_golang | v1.22.0 | Apache-2.0 | 있음 |
| github.com/prometheus/client_model | v0.6.2 | Apache-2.0 | 있음 |
| github.com/prometheus/common | v0.64.0 | Apache-2.0 | 있음 |
| github.com/prometheus/procfs | v0.15.1 | Apache-2.0 | 있음 |
| github.com/quic-go/quic-go → github.com/cloudflare/quic-go (바꿔 씀) | v0.0.0-20261201204347-3d60640f24e2 | MIT |  |
| github.com/rs/zerolog | v1.20.0 | MIT |  |
| github.com/russross/blackfriday/v2 | v2.1.0 | BSD-2-Clause |  |
| github.com/shirou/gopsutil/v4 | v4.26.3 | BSD-3-Clause |  |
| github.com/tklauser/go-sysconf | v0.3.16 | BSD-3-Clause |  |
| github.com/tklauser/numcpus | v0.11.0 | Apache-2.0 |  |
| github.com/urfave/cli/v2 → github.com/ipostelnik/cli/v2 (바꿔 씀) | v2.3.1-0.20210324024421-b6ea8234fe3d | MIT |  |
| go.opentelemetry.io/auto/sdk | v1.2.1 | Apache-2.0 |  |
| go.opentelemetry.io/contrib/propagators | v0.22.0 | Apache-2.0 |  |
| go.opentelemetry.io/otel | v1.47.0 | Apache-2.0 |  |
| go.opentelemetry.io/otel/exporters/otlp/otlptrace | v1.47.0 | Apache-2.0 |  |
| go.opentelemetry.io/otel/log | v1.47.0 | Apache-2.0 |  |
| go.opentelemetry.io/otel/metric | v1.47.0 | Apache-2.0 |  |
| go.opentelemetry.io/otel/sdk | v1.47.0 | Apache-2.0 |  |
| go.opentelemetry.io/otel/trace | v1.47.0 | Apache-2.0 |  |
| go.opentelemetry.io/proto/otlp | v1.11.0 | Apache-2.0 |  |
| go.uber.org/automaxprocs | v1.6.0 | MIT |  |
| golang.org/x/crypto | v0.60.0 | BSD-3-Clause |  |
| golang.org/x/net | v0.64.0 | BSD-3-Clause |  |
| golang.org/x/oauth2 | v0.36.0 | BSD-3-Clause |  |
| golang.org/x/sync | v0.25.0 | BSD-3-Clause |  |
| golang.org/x/sys | v0.50.0 | BSD-3-Clause |  |
| golang.org/x/term | v0.48.0 | BSD-3-Clause |  |
| golang.org/x/text | v0.44.0 | BSD-3-Clause |  |
| google.golang.org/genproto/googleapis/api | v0.0.0-20260720211330-0afa2a65878a | Apache-2.0 |  |
| google.golang.org/genproto/googleapis/rpc | v0.0.0-20260720211330-0afa2a65878a | Apache-2.0 |  |
| google.golang.org/grpc | v1.83.2 | Apache-2.0 | 있음 |
| google.golang.org/protobuf | v1.36.12 | BSD-3-Clause |  |
| gopkg.in/natefinch/lumberjack.v2 | v2.0.0 | MIT |  |
| gopkg.in/yaml.v2 | v2.4.0 | Apache-2.0 / MIT | 있음 |
| gopkg.in/yaml.v3 → gopkg.in/yaml.v3 (바꿔 씀) | v3.0.1 | Apache-2.0 + MIT | 있음 |
| nhooyr.io/websocket | v1.8.7 | MIT |  |
| zombiezen.com/go/capnproto2 | v2.18.0+incompatible | MIT |  |
