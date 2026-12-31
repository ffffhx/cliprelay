//go:build !windows

package transport

import (
	"syscall"
	"testing"
)

func TestUDPTransientENOBUFSAndEAGAINKeepsSessionAlive(t *testing.T) {
	runTransientWriteSurvivalTest(t, syscall.ENOBUFS, syscall.EAGAIN)
	runTransientWriteSurvivalTest(t, syscall.EWOULDBLOCK, syscall.ENOBUFS)
}
