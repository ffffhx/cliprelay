// Package transport adapts ClipRelay's existing socket-based engines to an
// application-owned network. UDP datagrams remain datagrams in both directions.
package transport

import (
	"context"
	"errors"
	"io"
	"net"
	"sync"
	"sync/atomic"
	"time"
)

type DialFunc func(context.Context, string, string) (net.Conn, error)
type AllowFunc func(net.Addr) bool

const (
	// udpSocketBufferBytes targets 4 MiB OS send/receive buffers on loopback
	// UDP sockets so video I-frame bursts do not overflow the kernel queue.
	udpSocketBufferBytes = 4 << 20
	// udpQueueCapacity bounds per-session packet buffering using drop-oldest
	// semantics so congestion sheds stale frames instead of stalling or killing
	// the forwarding session.
	udpQueueCapacity = 512
	// smallPacketCap covers standard 1024-1500 byte stream datagrams without
	// reserving 64 KiB per queued slot.
	smallPacketCap   = 2048
	largePacketCap   = 65535
	udpWriteDeadline = 2 * time.Second
)

var (
	smallPacketPool = sync.Pool{New: func() any { b := make([]byte, smallPacketCap); return &b }}
	largePacketPool = sync.Pool{New: func() any { b := make([]byte, largePacketCap); return &b }}

	udpTransientWriteDrops atomic.Uint64
	udpQueueOverflowDrops  atomic.Uint64
	udpLastDropReportNs    atomic.Int64
)

// UDPDropCounters reports aggregate non-fatal UDP packet drops for diagnostics.
type UDPDropCounters struct {
	TransientWriteDrops uint64
	QueueOverflowDrops  uint64
}

// SnapshotUDPDrops returns the cumulative non-fatal UDP drop counters.
func SnapshotUDPDrops() UDPDropCounters {
	return UDPDropCounters{
		TransientWriteDrops: udpTransientWriteDrops.Load(),
		QueueOverflowDrops:  udpQueueOverflowDrops.Load(),
	}
}

func recordTransientWriteDrop() {
	udpTransientWriteDrops.Add(1)
	now := time.Now().UnixNano()
	last := udpLastDropReportNs.Load()
	if now-last >= int64(5*time.Second) {
		udpLastDropReportNs.CompareAndSwap(last, now)
	}
}

// ConfigureUDPBuffers applies 4 MiB read and write buffers when supported by
// the underlying socket, falling back gracefully if the OS enforces a lower cap.
func ConfigureUDPBuffers(conn any) {
	type bufferSetter interface {
		SetReadBuffer(int) error
		SetWriteBuffer(int) error
	}
	setter, ok := conn.(bufferSetter)
	if !ok {
		return
	}
	for _, size := range []int{udpSocketBufferBytes, 2 << 20, 1 << 20, 512 << 10} {
		if setter.SetReadBuffer(size) == nil {
			break
		}
	}
	for _, size := range []int{udpSocketBufferBytes, 2 << 20, 1 << 20, 512 << 10} {
		if setter.SetWriteBuffer(size) == nil {
			break
		}
	}
}

func isTransientUDPWriteError(err error) bool {
	if err == nil {
		return false
	}
	if isTransientUDPWriteErrno(err) {
		return true
	}
	var netErr net.Error
	return errors.As(err, &netErr) && netErr.Timeout()
}

type pooledPacket struct {
	data   []byte
	pool   *sync.Pool
	holder *[]byte
}

func acquirePacket(src []byte) pooledPacket {
	var pool *sync.Pool
	if len(src) <= smallPacketCap {
		pool = &smallPacketPool
	} else {
		pool = &largePacketPool
	}
	holder := pool.Get().(*[]byte)
	buf := *holder
	if cap(buf) < len(src) {
		buf = make([]byte, len(src))
		*holder = buf
	}
	buf = buf[:len(src)]
	copy(buf, src)
	return pooledPacket{data: buf, pool: pool, holder: holder}
}

func (p *pooledPacket) release() {
	if p.pool != nil && p.holder != nil {
		*p.holder = (*p.holder)[:cap(*p.holder)]
		p.pool.Put(p.holder)
	}
	p.data = nil
	p.pool = nil
	p.holder = nil
}

type dropOldestQueue struct {
	mu     sync.Mutex
	ring   [udpQueueCapacity]pooledPacket
	head   int
	count  int
	closed bool
	ready  chan struct{}
}

func newDropOldestQueue() *dropOldestQueue {
	return &dropOldestQueue{ready: make(chan struct{}, 1)}
}

func (q *dropOldestQueue) push(pkt pooledPacket) {
	var evicted pooledPacket
	hasEvicted := false
	q.mu.Lock()
	if q.closed {
		q.mu.Unlock()
		pkt.release()
		return
	}
	if q.count == udpQueueCapacity {
		evicted = q.ring[q.head]
		q.ring[q.head] = pooledPacket{}
		q.head = (q.head + 1) % udpQueueCapacity
		q.count--
		hasEvicted = true
		udpQueueOverflowDrops.Add(1)
	}
	tail := (q.head + q.count) % udpQueueCapacity
	q.ring[tail] = pkt
	q.count++
	select {
	case q.ready <- struct{}{}:
	default:
	}
	q.mu.Unlock()
	if hasEvicted {
		evicted.release()
	}
}

func (q *dropOldestQueue) pop(ctx context.Context, done <-chan struct{}) (pooledPacket, bool) {
	for {
		q.mu.Lock()
		if q.count > 0 {
			pkt := q.ring[q.head]
			q.ring[q.head] = pooledPacket{}
			q.head = (q.head + 1) % udpQueueCapacity
			q.count--
			q.mu.Unlock()
			return pkt, true
		}
		if q.closed {
			q.mu.Unlock()
			return pooledPacket{}, false
		}
		q.mu.Unlock()
		select {
		case <-q.ready:
		case <-done:
			return pooledPacket{}, false
		case <-ctx.Done():
			return pooledPacket{}, false
		}
	}
}

func (q *dropOldestQueue) close() {
	q.mu.Lock()
	if q.closed {
		q.mu.Unlock()
		return
	}
	q.closed = true
	var leftover []pooledPacket
	if q.count > 0 {
		leftover = make([]pooledPacket, 0, q.count)
		for i := 0; i < q.count; i++ {
			idx := (q.head + i) % udpQueueCapacity
			leftover = append(leftover, q.ring[idx])
			q.ring[idx] = pooledPacket{}
		}
		q.head = 0
		q.count = 0
	}
	select {
	case q.ready <- struct{}{}:
	default:
	}
	q.mu.Unlock()
	for i := range leftover {
		leftover[i].release()
	}
}

// RecoveringUDP keeps a bound forwarding port alive until cancellation. A
// failed ReadFrom must not silently remove a port for the lifetime of the app.
// The old listener and its sessions are closed before binding its replacement.
// state is called serially and contains only listener errors, never payloads.
func RecoveringUDP(ctx context.Context, initial net.PacketConn, listen func() (net.PacketConn, error), dial DialFunc, target string, allow AllowFunc, state func(bool, error)) {
	if state == nil {
		state = func(bool, error) {}
	}
	listener := initial
	defer state(false, nil)
	for {
		state(true, nil)
		err := UDP(ctx, listener, dial, target, allow)
		if ctx.Err() != nil {
			return
		}
		if err == nil {
			err = errors.New("UDP listener stopped")
		}
		state(false, err)
		delay := 250 * time.Millisecond
		for {
			timer := time.NewTimer(delay)
			select {
			case <-ctx.Done():
				timer.Stop()
				return
			case <-timer.C:
			}
			listener, err = listen()
			if err == nil {
				break
			}
			state(false, err)
			if delay < 2*time.Second {
				delay *= 2
			}
		}
	}
}

// TCP serves an already bound listener until ctx is cancelled. allow is required
// so a caller cannot accidentally expose a local service to the whole tailnet.
func TCP(ctx context.Context, listener net.Listener, dial DialFunc, target string, allow AllowFunc) error {
	if allow == nil {
		return errors.New("missing peer authorization")
	}
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	stop := context.AfterFunc(ctx, func() { listener.Close() })
	defer stop()
	defer listener.Close()
	var workers sync.WaitGroup
	defer func() { cancel(); workers.Wait() }()
	// A socket relay must not create an unbounded number of upstream connections.
	slots := make(chan struct{}, 32)
	for {
		incoming, err := listener.Accept()
		if err != nil {
			if ctx.Err() != nil {
				return nil
			}
			return err
		}
		if !allow(incoming.RemoteAddr()) {
			incoming.Close()
			continue
		}
		select {
		case slots <- struct{}{}:
		default:
			incoming.Close()
			continue
		}
		workers.Add(1)
		go func() {
			defer workers.Done()
			defer func() { <-slots }()
			defer incoming.Close()
			dialCtx, cancel := context.WithTimeout(ctx, 10*time.Second)
			outgoing, err := dial(dialCtx, "tcp", target)
			cancel()
			if err != nil {
				return
			}
			defer outgoing.Close()
			closeOnCancel := context.AfterFunc(ctx, func() { incoming.Close(); outgoing.Close() })
			defer closeOnCancel()
			closed := make(chan struct{})
			go func() {
				io.Copy(outgoing, incoming)
				if half, ok := outgoing.(interface{ CloseWrite() error }); ok {
					half.CloseWrite()
				} else {
					outgoing.Close()
				}
				close(closed)
			}()
			io.Copy(incoming, outgoing)
			incoming.Close()
			outgoing.Close()
			<-closed
		}()
	}
}

// UDP forwards each sender through a separate connected UDP socket, preserving
// replies and packet boundaries. It bounds both concurrent senders and idle time.
// Cancellation closes the listener, pending dials and all active sessions.
func UDP(ctx context.Context, listener net.PacketConn, dial DialFunc, target string, allow AllowFunc) error {
	if allow == nil {
		return errors.New("missing peer authorization")
	}
	ConfigureUDPBuffers(listener)
	ctx, cancel := context.WithCancel(ctx)
	defer cancel()
	stop := context.AfterFunc(ctx, func() { listener.Close() })
	defer stop()
	defer listener.Close()
	type session struct {
		toUpstream *dropOldestQueue
	}
	var mu sync.Mutex
	sessions := make(map[string]*session)
	var workers sync.WaitGroup
	defer func() { cancel(); workers.Wait() }()
	buffer := make([]byte, largePacketCap)
	for {
		n, source, err := listener.ReadFrom(buffer)
		if err != nil {
			if ctx.Err() != nil {
				return nil
			}
			return err
		}
		if !allow(source) {
			continue
		}
		key := source.String()
		mu.Lock()
		s := sessions[key]
		if s == nil && len(sessions) < 16 {
			s = &session{toUpstream: newDropOldestQueue()}
			sessions[key] = s
			workers.Add(1)
			go func(s *session, source net.Addr, key string) {
				defer workers.Done()
				defer func() {
					mu.Lock()
					delete(sessions, key)
					mu.Unlock()
					s.toUpstream.close()
				}()
				dialCtx, cancelDial := context.WithTimeout(ctx, 10*time.Second)
				upstream, err := dial(dialCtx, "udp", target)
				cancelDial()
				if err != nil {
					return
				}
				ConfigureUDPBuffers(upstream)
				defer upstream.Close()
				closeOnCancel := context.AfterFunc(ctx, func() { upstream.Close() })
				defer closeOnCancel()
				toDownstream := newDropOldestQueue()
				done := make(chan struct{})
				var subWorkers sync.WaitGroup
				subWorkers.Add(2)
				// Reader goroutine: drain upstream packets into bounded drop-oldest queue
				// so transient loopback congestion never stalls upstream reads.
				go func() {
					defer subWorkers.Done()
					defer close(done)
					defer toDownstream.close()
					buf := make([]byte, largePacketCap)
					for {
						upstream.SetReadDeadline(time.Now().Add(60 * time.Second))
						n, err := upstream.Read(buf)
						if err != nil {
							return
						}
						toDownstream.push(acquirePacket(buf[:n]))
					}
				}()
				// Writer goroutine: write queued replies back to the loopback listener.
				// Transient write errors (ENOBUFS/EAGAIN/EWOULDBLOCK/timeout) drop only
				// that packet and keep the UDP session alive.
				go func() {
					defer subWorkers.Done()
					for {
						pkt, ok := toDownstream.pop(ctx, done)
						if !ok {
							return
						}
						_, err := listener.WriteTo(pkt.data, source)
						pkt.release()
						if err != nil {
							if ctx.Err() != nil {
								return
							}
							if isTransientUDPWriteError(err) {
								recordTransientWriteDrop()
								continue
							}
							upstream.Close()
							return
						}
					}
				}()
				defer func() {
					upstream.Close()
					toDownstream.close()
					subWorkers.Wait()
				}()
				for {
					pkt, ok := s.toUpstream.pop(ctx, done)
					if !ok {
						return
					}
					upstream.SetWriteDeadline(time.Now().Add(udpWriteDeadline))
					_, err := upstream.Write(pkt.data)
					pkt.release()
					if err != nil {
						if ctx.Err() != nil {
							return
						}
						if isTransientUDPWriteError(err) {
							recordTransientWriteDrop()
							continue
						}
						return
					}
				}
			}(s, source, key)
		}
		mu.Unlock()
		if s != nil {
			s.toUpstream.push(acquirePacket(buffer[:n]))
		}
	}
}
