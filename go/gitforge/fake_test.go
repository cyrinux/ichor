package gitforge

import (
	"io"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"sync"
	"testing"
)

// forgeCall is one request a fakeForge got.
type forgeCall struct {
	Request string // "METHOD /escaped/path?query"
	Header  http.Header
	Body    string
}

// forgeAnswer is what a fakeForge says; Status 0 is 200.
type forgeAnswer struct {
	Status int
	Header map[string]string
	Body   string
}

// fakeForge answers each request, named "METHOD /path?query", with its answers in turn (the last
// one again once they run out), a request it does not know with a 404, and keeps what it was sent.
type fakeForge struct {
	*httptest.Server

	mu      sync.Mutex
	answers map[string][]forgeAnswer
	calls   []forgeCall
}

func newFakeForge(t *testing.T, answers map[string][]forgeAnswer) *fakeForge {
	t.Helper()

	f := &fakeForge{answers: answers}
	f.Server = httptest.NewServer(f)
	t.Cleanup(f.Close)

	return f
}

func (f *fakeForge) ServeHTTP(w http.ResponseWriter, r *http.Request) {
	body, _ := io.ReadAll(r.Body) //nolint:errcheck
	key := r.Method + " " + r.URL.RequestURI()

	f.mu.Lock()
	f.calls = append(f.calls, forgeCall{Request: key, Header: r.Header.Clone(), Body: string(body)})

	a := forgeAnswer{Status: http.StatusNotFound, Body: `{"message":"Not Found"}`}
	if left := f.answers[key]; len(left) > 0 {
		a = left[0]
		if len(left) > 1 {
			f.answers[key] = left[1:]
		}
	}
	f.mu.Unlock()

	for k, v := range a.Header {
		w.Header().Set(k, v)
	}

	if a.Status != 0 {
		w.WriteHeader(a.Status)
	}

	_, _ = io.WriteString(w, a.Body)
}

func (f *fakeForge) seen() []forgeCall {
	f.mu.Lock()
	defer f.mu.Unlock()

	return slices.Clone(f.calls)
}

// requests are the requests seen, in order.
func (f *fakeForge) requests() []string {
	var out []string
	for _, c := range f.seen() {
		out = append(out, c.Request)
	}

	return out
}

func (f *fakeForge) wantRequests(t *testing.T, want ...string) {
	t.Helper()

	if got := f.requests(); !slices.Equal(got, want) {
		t.Errorf("requests\n%s\nwant\n%s", strings.Join(got, "\n"), strings.Join(want, "\n"))
	}
}

// okBody is a 200 with body.
func okBody(body string) []forgeAnswer { return []forgeAnswer{{Body: body}} }

var testRepo = RepoRef{Host: "127.0.0.1", Owner: "ops", Name: "fleet"}
