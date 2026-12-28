// Package ngrokshell는 ngrok-go(v2)를 안드로이드 앱에 묶는 작은 껍데기다(기획서 NG-FR-1·4).
// gomobile bind가 이 패키지를 Java 클래스 `ngrokshell.Ngrokshell`로 바꾼다.
//
// 밖으로 넘기는 것은 공개 주소, 오류 번호, 요청 수, 바이트 수뿐이다. 요청 경로·머리말·업체의 오류 글·토큰은 넘기지 않고 기록하지도 않는다.
// 하지 않는 것: 주소 나눠 쓰기(pooling)를 켜지 않는다(NG-FR-11), ngrok이 보내는 원격 명령(멈추기·다시 켜기·업데이트)을 받는 처리기를 등록하지 않는다(NG-FR-15),
// 라이브러리 자체 로그를 끈다(NG-FR-21).
package ngrokshell

import (
	"context"
	"errors"
	"io"
	"log/slog"
	"regexp"
	"sync"
	"sync/atomic"
	"time"

	"golang.ngrok.com/ngrok/v2"
)

func init() {
	// 라이브러리가 기본 로거로 쓰는 곳이 있어(주소·토큰 등이 글에 섞일 수 있다) 아무 데도 쓰지 않게 한다.
	slog.SetDefault(slog.New(slog.NewTextHandler(io.Discard, nil)))
}

// Listener는 앱(Kotlin)이 구현해 받는 알림이다. 호출은 서로 다른 고루틴에서 올 수 있다.
type Listener interface {
	// OnReady는 공개 주소가 열렸을 때 한 번 온다.
	OnReady(url string)
	// OnState는 "up"(붙음) 또는 "reconnecting"(끊겨 라이브러리가 다시 붙는 중)이다.
	OnState(state string)
	// OnTraffic은 지난번 알림 이후 늘어난 요청 수와 나간·들어온 바이트다(바깥에서 본 방향: 들어온 = 바깥이 보낸 것).
	OnTraffic(requests int64, bytesIn int64, bytesOut int64)
}

const (
	// ReconnectGiveUp은 끊긴 채 이만큼 지나면 닫고 "network"로 끝낸다(NG-FR-13).
	reconnectGiveUp = 2 * time.Minute
	trafficEvery    = 2 * time.Second
	// 연결에 걸리는 시간 상한(처음 열 때).
	connectTimeout = 45 * time.Second
)

var (
	mu     sync.Mutex
	cancel context.CancelFunc
)

// Run은 터널을 한 번 열고 **닫힐 때까지 붙잡는다**. 돌아오는 값은 끝난 이유다:
//
//	"closed"          — Close로 닫음
//	"network"         — 2분 안에 다시 붙지 못함, 또는 처음 연결이 시간 안에 안 됨
//	"ERR_NGROK_nnn"   — ngrok이 준 오류 번호(앱이 뜻으로 바꾼다)
//	"start_failed"    — 번호를 모르는 그 밖의 오류(글은 넘기지 않는다)
//
// token은 이 호출 동안 Go 안에 사본이 남는다(다시 붙을 때 필요해서, NG-FR-22). 호출한 쪽은 자기 바이트 배열을 지운다.
// 이미 열려 있으면 "start_failed"로 바로 돌아온다(두 세션을 만들지 않는다).
func Run(port int, token []byte, l Listener) string {
	mu.Lock()
	if cancel != nil {
		mu.Unlock()
		return "start_failed"
	}
	ctx, c := context.WithCancel(context.Background())
	cancel = c
	mu.Unlock()
	defer func() {
		c()
		mu.Lock()
		cancel = nil
		mu.Unlock()
	}()

	// 연결·끊김 알림은 이벤트로 받는다. 요청 수·바이트는 센다(경로·머리말은 읽지 않는다).
	var requests, bytesIn, bytesOut atomic.Int64
	events := make(chan ngrok.Event, 64)
	// 처음 연결에서 업체가 번호 있는 오류(예: 인증 거절 105)를 주면 라이브러리는 마감까지 계속 다시 시도한다 — 그동안 사람이 오래 기다리지 않게
	// 그 번호를 받는 즉시 연결을 그만두고 번호를 돌려준다. 번호 없는 망 오류는 기존대로 다시 시도한다.
	var firstCode atomic.Value // string
	var connectCancel context.CancelFunc
	var connectMu sync.Mutex
	handler := func(e ngrok.Event) {
		switch ev := e.(type) {
		case *ngrok.EventHTTPRequestComplete:
			requests.Add(1)
			_ = ev
		case *ngrok.EventConnectionClosed:
			bytesIn.Add(ev.BytesIn)
			bytesOut.Add(ev.BytesOut)
		case *ngrok.EventAgentConnectSucceeded, *ngrok.EventAgentDisconnected:
			if d, ok := e.(*ngrok.EventAgentDisconnected); ok && d.Error != nil {
				code := errorCode(d.Error)
				if code != "" && firstCode.Load() == nil {
					firstCode.Store(code)
					connectMu.Lock()
					if connectCancel != nil {
						connectCancel()
					}
					connectMu.Unlock()
				}
			}
			select { // 막지 않는다(처리기는 막히면 안 된다)
			case events <- e:
			default:
			}
		}
	}

	agent, err := ngrok.NewAgent(
		ngrok.WithAuthtoken(string(token)),
		ngrok.WithAutoConnect(false),
		ngrok.WithEventHandler(handler),
		ngrok.WithLogger(slog.New(slog.NewTextHandler(io.Discard, nil))),
		ngrok.WithClientInfo("errandy", "1", ""),
	)
	if err != nil {
		return reason(err)
	}
	// ⚠️ Connect에 준 컨텍스트는 세션이 사는 동안 쓰인다 — 연결에 성공한 뒤에 취소하면 세션이 닫힌다("session closed", 진짜 계정 시험에서 발견).
	// 그래서 시간 상한은 WithTimeout이 아니라 타이머로 걸고, 성공하면 타이머만 멈춘다. 컨텍스트는 Run이 끝날 때(defer)까지 살려 둔다.
	connectCtx, cancelConnect := context.WithCancel(ctx)
	defer cancelConnect()
	connectMu.Lock()
	connectCancel = cancelConnect
	connectMu.Unlock()
	timeout := time.AfterFunc(connectTimeout, cancelConnect)
	err = agent.Connect(connectCtx)
	timeout.Stop()
	connectMu.Lock()
	connectCancel = nil // 연결이 끝났다 — 이후 이벤트가 이 컨텍스트를 취소하지 않게
	connectMu.Unlock()
	if err != nil {
		if ctx.Err() != nil {
			return "closed"
		}
		if code, ok := firstCode.Load().(string); ok {
			return code
		}
		return reason(err)
	}
	defer agent.Disconnect() // 닫은 뒤 ngrok 쪽에 세션이 남지 않게(NG-FR-14)

	// 주소는 따로 정하지 않는다: 계정의 무료 고정 주소가 저절로 쓰인다(NG-FR-10). 주소 나눠 쓰기는 켜지 않는다(NG-FR-11).
	fwd, err := agent.Forward(ctx, ngrok.WithUpstream("http://127.0.0.1:"+itoa(port)))
	if err != nil {
		if ctx.Err() != nil {
			return "closed"
		}
		return reason(err)
	}
	defer fwd.Close()
	u := fwd.URL()
	l.OnReady(u.String())
	l.OnState("up")

	ticker := time.NewTicker(trafficEvery)
	defer ticker.Stop()
	var lastReq, lastIn, lastOut int64
	var giveUp <-chan time.Time
	var giveUpTimer *time.Timer
	for {
		select {
		case <-ctx.Done():
			return "closed"
		case <-fwd.Done():
			if ctx.Err() != nil {
				return "closed"
			}
			return "network"
		case e := <-events:
			switch e.(type) {
			case *ngrok.EventAgentDisconnected:
				// 연결된 뒤에도 업체가 인증 거절·한도·주소 겹침 번호를 주면 다시 붙어도 같으므로 2분을 기다리지 않고 그 번호로 끝낸다(검수 M-1).
				if d, ok := e.(*ngrok.EventAgentDisconnected); ok && d.Error != nil {
					if code := errorCode(d.Error); isTerminal(code) {
						return code
					}
				}
				l.OnState("reconnecting")
				if giveUpTimer == nil {
					giveUpTimer = time.NewTimer(reconnectGiveUp)
					giveUp = giveUpTimer.C
				}
			case *ngrok.EventAgentConnectSucceeded:
				if giveUpTimer != nil { // 2분 안에 돌아왔다: 상태는 켜짐 그대로, 주소 바뀜 알림은 없다(NG-AC-2)
					giveUpTimer.Stop()
					giveUpTimer, giveUp = nil, nil
					l.OnState("up")
				}
			}
		case <-giveUp:
			return "network"
		case <-ticker.C:
			r, i, o := requests.Load(), bytesIn.Load(), bytesOut.Load()
			if r != lastReq || i != lastIn || o != lastOut {
				l.OnTraffic(r-lastReq, i-lastIn, o-lastOut)
				lastReq, lastIn, lastOut = r, i, o
			}
		}
	}
}

// Close는 열려 있는 터널을 닫는다(없으면 아무 일도 없다 — 시작 전의 Close를 기억하지 않는다: 묵은 Close가 곧 다시 켠 Run을 죽이지 않게, 검수 L-4).
// Run이 시작하기 전에 온 닫기는 부르는 쪽(NgrokDriver)이 Run이 끝날 때까지 되풀이한다.
func Close() {
	mu.Lock()
	c := cancel
	mu.Unlock()
	if c != nil {
		c()
	}
}

// reason은 오류를 앱에 넘길 짧은 값으로 바꾼다. 업체의 오류 글은 넘기지 않는다.
func reason(err error) string {
	if code := errorCode(err); code != "" {
		return code
	}
	var ne ngrok.Error
	if errors.As(err, &ne) {
		return "start_failed"
	}
	if errors.Is(err, context.DeadlineExceeded) {
		return "network"
	}
	return networkOrFailed(err)
}

// errorCode는 오류에서 ngrok 번호("ERR_NGROK_nnn")만 뽑는다. 업체의 글은 넘기지도 남기지도 않는다.
func errorCode(err error) string {
	var ne ngrok.Error
	if errors.As(err, &ne) && ne.Code() != "" {
		return ne.Code()
	}
	return codePattern.FindString(err.Error())
}

var codePattern = regexp.MustCompile(`ERR_NGROK_[0-9]{1,5}`)

// isTerminal은 다시 붙어도 달라지지 않는 업체 번호인지(인증 거절 105~107, 켜 둔 수 108, 주소 겹침 334, 한도 725·727).
func isTerminal(code string) bool {
	switch code {
	case "ERR_NGROK_105", "ERR_NGROK_106", "ERR_NGROK_107", "ERR_NGROK_108", "ERR_NGROK_334", "ERR_NGROK_725", "ERR_NGROK_727":
		return true
	}
	return false
}

func itoa(n int) string {
	if n == 0 {
		return "0"
	}
	var b [12]byte
	i := len(b)
	neg := n < 0
	if neg {
		n = -n
	}
	for n > 0 {
		i--
		b[i] = byte('0' + n%10)
		n /= 10
	}
	if neg {
		i--
		b[i] = '-'
	}
	return string(b[i:])
}
