package ngrokshell

import (
	"errors"
	"net"
	"os"
)

// networkOrFailed는 번호 없는 오류를 "망 문제"와 "그 밖"으로 가른다(글은 읽지 않는다).
func networkOrFailed(err error) string {
	var ne net.Error
	var oe *net.OpError
	var de *net.DNSError
	switch {
	case errors.As(err, &de), errors.As(err, &oe), errors.As(err, &ne), errors.Is(err, os.ErrDeadlineExceeded):
		return "network"
	}
	return "start_failed"
}
