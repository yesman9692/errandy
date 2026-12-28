//go:build tools

// gomobile bind가 생성한 코드가 쓰는 golang.org/x/mobile/bind를 go.mod에 붙들어 둔다(go mod tidy가 지우지 않게).
package ngrokshell

import _ "golang.org/x/mobile/bind"
