package httpx

import (
	"context"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"os"
	"strings"
	"testing"
	"time"

	"golang.org/x/crypto/ssh"
)

func TestRedirectLimit(t *testing.T) {
	req, err := http.NewRequest(http.MethodGet, "https://example.org", nil)
	if err != nil {
		t.Fatal(err)
	}

	for followed, refused := range map[int]bool{maxRedirects - 1: false, maxRedirects: true, maxRedirects + 1: true} {
		if err := HTTPSRedirectsOnly(req, make([]*http.Request, followed)); (err != nil) != refused {
			t.Errorf("after %d redirects: %v", followed, err)
		}
	}
}

// Only a connection that broke is worth a second SSH connection: anything the bastion said, or
// a caller that gave up, is the answer.
func TestRetryable(t *testing.T) {
	over, cancel := context.WithCancel(context.Background())
	cancel()

	wrap := func(err error) error { return fmt.Errorf("wrapped: %w", err) }

	for _, tc := range []struct {
		name string
		ctx  context.Context //nolint:containedctx // a table of them
		err  error
		want bool
	}{
		{"broken", context.Background(), io.EOF, true},
		{"the caller gave up", over, io.EOF, false},
		{"forward refused", context.Background(), wrap(&ssh.OpenChannelError{}), false},
		{"already worded", context.Background(), wrap(&BastionError{}), false},
		{"another host key", context.Background(), wrap(&hostKeyMismatch{}), false},
		{"sign-in refused", context.Background(), errors.New("ssh: unable to authenticate"), false},
		{"not reached", context.Background(), errors.Join(errDialFailed, io.EOF), false},
	} {
		if got := retryable(tc.ctx, tc.err); got != tc.want {
			t.Errorf("%s: %v", tc.name, got)
		}
	}
}

// failingConn fails its reads and writes with err.
type failingConn struct {
	net.Conn
	err    error
	closed int
}

func (c *failingConn) Read([]byte) (int, error)  { return 1, c.err }
func (c *failingConn) Write([]byte) (int, error) { return 1, c.err }
func (c *failingConn) Close() error              { c.closed++; return nil }

// An error is a timeout only once a deadline passed; what the connection said otherwise stands.
func TestDeadlineConnErrors(t *testing.T) {
	ops := map[string]func(net.Conn) (int, error){
		"read":  func(c net.Conn) (int, error) { return c.Read(make([]byte, 1)) },
		"write": func(c net.Conn) (int, error) { return c.Write([]byte("x")) },
	}

	for name, op := range ops {
		for _, err := range []error{nil, io.ErrUnexpectedEOF} {
			c := newDeadlineConn(&failingConn{err: err}, nil)
			if n, got := op(c); n != 1 || !errors.Is(got, err) {
				t.Errorf("%s: %d, %v, want %v", name, n, got, err)
			}
		}

		inner := &failingConn{}

		c := newDeadlineConn(inner, nil)
		if err := c.SetDeadline(time.Now().Add(-time.Second)); err != nil {
			t.Fatal(err)
		}

		if n, err := op(c); n != 0 || !errors.Is(err, os.ErrDeadlineExceeded) || inner.closed == 0 {
			t.Errorf("%s after a deadline in the past: %d, %v, closed %d times", name, n, err, inner.closed)
		}
	}

	// The deadline passes during the call: what was done counts, the error is the timeout.
	for name, op := range ops {
		client, server := net.Pipe()
		t.Cleanup(func() { _ = server.Close() })

		c := newDeadlineConn(client, nil)
		_ = c.SetReadDeadline(time.Now().Add(20 * time.Millisecond))
		_ = c.SetWriteDeadline(time.Now().Add(20 * time.Millisecond))

		if _, err := op(c); !errors.Is(err, os.ErrDeadlineExceeded) {
			t.Errorf("%s while the deadline passes: %v", name, err)
		}
	}
}

func TestDeadlineConnClosesOnce(t *testing.T) {
	inner, released := &failingConn{}, 0
	c := newDeadlineConn(inner, func() { released++ })

	_ = c.SetDeadline(time.Now().Add(time.Hour))

	for range 2 {
		if err := c.Close(); err != nil {
			t.Error(err)
		}
	}

	if inner.closed != 1 || released != 1 {
		t.Errorf("closed %d times, released %d times", inner.closed, released)
	}
}

// oneAnswerProxy takes one connection after the other, says answer to each and leaves it open.
func oneAnswerProxy(t *testing.T, answer string) string {
	t.Helper()

	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}

	t.Cleanup(func() { _ = listener.Close() })

	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}

			t.Cleanup(func() { _ = conn.Close() })

			_, _ = conn.Read(make([]byte, 1024))
			_, _ = io.WriteString(conn, answer)
		}
	}()

	return listener.Addr().String()
}

func TestProxyCONNECTAnswers(t *testing.T) {
	for _, tc := range []struct{ name, answer, want string }{
		{"open", "HTTP/1.1 200 Connection established\r\n\r\n", ""},
		{"refused", "HTTP/1.1 407 Proxy Authentication Required\r\nContent-Length: 0\r\n\r\n", "CONNECT answered 407"},
		{"not a tunnel", "HTTP/1.1 204 No Content\r\n\r\n", "CONNECT answered 204"},
		{"not HTTP", "SSH-2.0-x\r\n\r\n", "malformed HTTP"},
	} {
		d := NewProxyDialer(mustParseProxy(t, "http://me:secret@"+oneAnswerProxy(t, tc.answer)), 5*time.Second)

		conn, err := d.DialContext(t.Context(), "tcp", "example.org:443")
		if conn != nil {
			_ = conn.Close()
		}

		var refused *ProxyError
		if (tc.want == "") != (err == nil) || err != nil && (!errors.As(err, &refused) || !strings.Contains(refused.Err.Error(), tc.want) || strings.Contains(err.Error(), "secret")) {
			t.Errorf("%s: %v (%v), want %q", tc.name, err, errors.Unwrap(err), tc.want)
		}
	}
}

// A proxy that never answers is given up on at the timeout, or when the caller gives up.
func TestProxyThatNeverAnswers(t *testing.T) {
	addr := oneAnswerProxy(t, "")

	if _, err := NewProxyDialer(mustParseProxy(t, "http://"+addr), 50*time.Millisecond).DialContext(t.Context(), "tcp", "example.org:443"); !errors.Is(err, context.DeadlineExceeded) {
		t.Errorf("timeout: %v", err)
	}

	ctx, cancel := context.WithCancel(t.Context())
	time.AfterFunc(50*time.Millisecond, cancel)

	if _, err := NewProxyDialer(mustParseProxy(t, "http://"+addr), time.Minute).DialContext(ctx, "tcp", "example.org:443"); !errors.Is(err, context.Canceled) {
		t.Errorf("cancelled: %v", err)
	}
}
