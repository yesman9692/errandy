package ngrokshell

import (
	"errors"
	"testing"
)

func TestErrorCodeAndTerminal(t *testing.T) {
	cases := map[string]struct {
		code     string
		terminal bool
	}{
		"authentication failed: ERR_NGROK_105 invalid": {"ERR_NGROK_105", true},
		"ERR_NGROK_334 the endpoint is already online": {"ERR_NGROK_334", true},
		"x ERR_NGROK_108 y":                            {"ERR_NGROK_108", true},
		"ERR_NGROK_725":                                {"ERR_NGROK_725", true},
		"ERR_NGROK_9999 other":                         {"ERR_NGROK_9999", false},
		"dial tcp: no such host":                       {"", false},
	}
	for msg, want := range cases {
		got := errorCode(errors.New(msg))
		if got != want.code {
			t.Errorf("%q: 번호 %q, 기대 %q", msg, got, want.code)
		}
		if isTerminal(got) != want.terminal {
			t.Errorf("%q: terminal %v", msg, isTerminal(got))
		}
	}
}

// 시작 전의 Close는 기억하지 않는다 — 묵은 Close가 곧 다시 켠 Run을 죽이면 안 된다(검수 L-4).
func TestCloseWithoutRunIsForgotten(t *testing.T) {
	Close()
	mu.Lock()
	idle := cancel == nil
	mu.Unlock()
	if !idle {
		t.Fatal("닫기가 상태를 남겼다")
	}
}
