//go:build !windows

package transport

import (
	"errors"
	"syscall"
)

func isTransientUDPWriteErrno(err error) bool {
	return errors.Is(err, syscall.ENOBUFS) ||
		errors.Is(err, syscall.EAGAIN) ||
		errors.Is(err, syscall.EWOULDBLOCK)
}
