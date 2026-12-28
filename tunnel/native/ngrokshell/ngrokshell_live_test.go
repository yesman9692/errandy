package ngrokshell

import (
	"os"
	"testing"
)

type nopListener struct{}

func (nopListener) OnReady(url string)                          {}
func (nopListener) OnState(state string)                        {}
func (nopListener) OnTraffic(requests, bytesIn, bytesOut int64) {}

// 일부러 틀린(표시용 가짜) 토큰으로 진짜 ngrok에 붙어 인증 거절 번호가 오는지 본다(NG-AC-8). 계정이 필요 없고 누구의 터널에도 닿지 않는다.
// 실수로 돌지 않게 환경 변수 ERRANDY_NGROK_LIVE=1일 때만 돈다.
func TestLiveWrongTokenIsRejected(t *testing.T) {
	if os.Getenv("ERRANDY_NGROK_LIVE") != "1" {
		t.Skip("ERRANDY_NGROK_LIVE=1일 때만")
	}
	got := Run(18080, []byte("TESTTOKEN_not_a_real_secret_0001"), nopListener{})
	t.Logf("result=%s", got)
	if got == "closed" || got == "" {
		t.Fatalf("예상 밖 결과: %q", got)
	}
}
