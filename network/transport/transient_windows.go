//go:build windows

package transport

import (
	"errors"
	"syscall"
)

const (
	wsaEWouldBlock syscall.Errno = 10035
	wsaENoBufs     syscall.Errno = 10055
)

func isTransientUDPWriteErrno(err error) bool {
	return errors.Is(err, wsaENoBufs) || errors.Is(err, wsaEWouldBlock)
}
