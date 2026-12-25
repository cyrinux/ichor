package argocd

import (
	"errors"
	"io"
	"strings"
	"testing"
	"unicode/utf8"
)

// scripted is a connection whose far end says answers, whatever it is sent.
type scripted struct {
	io.Reader
	sent strings.Builder
}

func (s *scripted) Write(p []byte) (int, error) { return s.sent.Write(p) }

func scriptedRedis(answers string, maxValue int) (*respClient, *scripted) {
	conn := &scripted{Reader: strings.NewReader(answers)}

	return newRespClient(conn, maxValue), conn
}

// What is not a well-formed answer is an error, never a crash: a length is the server's word,
// so no memory is taken on the strength of it.
func TestRespMalformedReplies(t *testing.T) {
	for reply, want := range map[string]string{
		"":                                 "EOF",
		"\r\n":                             "empty reply",
		":x\r\n":                           "bad integer",
		"$x\r\n":                           "bad bulk length",
		"*x\r\n":                           "bad array length",
		"$9\r\n123456789\r\n":              "larger than the app reads",
		"$8\r\n1234":                       "unexpected EOF",
		"*3\r\n+a\r\n":                     "EOF",
		"*9223372036854775807\r\n":         "EOF",
		"*2\r\n+a\r\n-ERR nested\r\n":      "ERR nested",
		"<html>" + strings.Repeat("x", 80): "EOF",
		"<html>\r\n":                       "not a Redis server",
	} {
		c, _ := scriptedRedis(reply, 8)
		if v, err := c.reply(); err == nil || !strings.Contains(err.Error(), want) {
			t.Errorf("%.40q: got %v, %v, want an error with %q", reply, v, err, want)
		}
	}
}

func TestRespLimitsAndNils(t *testing.T) {
	c, _ := scriptedRedis("$8\r\n12345678\r\n$0\r\n\r\n*0\r\n*-1\r\n$-1\r\n", 8)

	if v, err := c.reply(); err != nil || v != "12345678" {
		t.Errorf("a value of exactly the limit: %v, %v", v, err)
	}

	if v, err := c.reply(); err != nil || v != "" {
		t.Errorf("an empty value: %v, %v", v, err)
	}

	if v, err := c.reply(); err != nil || len(v.([]any)) != 0 {
		t.Errorf("an empty array: %v, %v", v, err)
	}

	for _, what := range []string{"array", "bulk"} {
		if _, err := c.reply(); !errors.Is(err, errRespNil) {
			t.Errorf("nil %s: %v", what, err)
		}
	}
}

func TestRespAuth(t *testing.T) {
	c, conn := scriptedRedis("", 8)
	if err := c.auth(""); err != nil || conn.sent.Len() != 0 {
		t.Errorf("no password: %v, sent %q", err, conn.sent.String())
	}

	for reply, refused := range map[string]bool{
		"+OK\r\n": false,
		"-ERR AUTH <password> called without any password configured for the default user\r\n": false,
		"-WRONGPASS invalid username-password pair\r\n":                                        true,
	} {
		c, conn := scriptedRedis(reply, 8)
		if err := c.auth("pw"); (err != nil) != refused {
			t.Errorf("%q: %v", reply, err)
		}

		if conn.sent.String() != "*2\r\n$4\r\nAUTH\r\n$2\r\npw\r\n" {
			t.Errorf("sent %q", conn.sent.String())
		}
	}
}

func TestRespFindValue(t *testing.T) {
	const none = "*2\r\n$1\r\n0\r\n*0\r\n"

	for _, tc := range []struct{ name, replies, want, err string }{
		{"nothing", none, "", ""},
		{"on the second page", "*2\r\n$1\r\n7\r\n*0\r\n*2\r\n$1\r\n0\r\n*1\r\n$4\r\napp|\r\n$2\r\nv1\r\n", "v1", ""},
		// MATCH is the server's: a key that does not start with the prefix is not read.
		{"another key", "*2\r\n$1\r\n0\r\n*2\r\n$3\r\nfoo\r\n$5\r\napp|x\r\n$2\r\nv2\r\n", "v2", ""},
		{"expired in between", "*2\r\n$1\r\n0\r\n*1\r\n$4\r\napp|\r\n$-1\r\n", "", ""},
		{"GET fails", "*2\r\n$1\r\n0\r\n*1\r\n$4\r\napp|\r\n-ERR gone\r\n", "", "ERR gone"},
		{"SCAN fails", "-NOPERM\r\n", "", "NOPERM"},
		{"not a page", "+OK\r\n", "", "unexpected SCAN reply"},
		{"half a page", "*1\r\n$1\r\n0\r\n", "", "unexpected SCAN reply"},
		{"no cursor", "*2\r\n$-1\r\n*0\r\n", "", ""},
	} {
		c, conn := scriptedRedis(tc.replies, 64)

		got, err := c.findValue("app|")
		if string(got) != tc.want || (tc.err == "") != (err == nil) || err != nil && !strings.Contains(err.Error(), tc.err) {
			t.Errorf("%s: got %q, %v", tc.name, got, err)
		}

		if tc.name == "on the second page" && !strings.Contains(conn.sent.String(), "SCAN\r\n$1\r\n7\r\n") {
			t.Errorf("the cursor was not followed: %q", conn.sent.String())
		}
	}
}

func TestClipUTF8(t *testing.T) {
	for _, tc := range []struct {
		in    string
		limit int
		want  string
	}{
		{"abcd", 4, "abcd"},
		{"abcde", 4, "abcd…"},
		{"abcé", 4, "abc…"}, // é is two bytes: never cut in half
		{"é", 1, "…"},
		{"a\xffb", 10, "a\uFFFDb"},
	} {
		if got := clipUTF8(tc.in, tc.limit); got != tc.want || !utf8.ValidString(got) {
			t.Errorf("clipUTF8(%q, %d) = %q, want %q", tc.in, tc.limit, got, tc.want)
		}
	}
}
