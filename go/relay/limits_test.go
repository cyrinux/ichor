package relay

import (
	"errors"
	"log/slog"
	"net/http"
	"strings"
	"testing"
	"time"
)

func TestDeviceLimits(t *testing.T) {
	base := Device{ID: "p", Platform: PlatformNtfy, Endpoint: "https://ntfy.example/t"}
	with := func(edit func(*Device)) Device {
		d := base
		edit(&d)

		return d
	}
	address := func(n int) string {
		const head = "https://ntfy.example/"

		return head + strings.Repeat("x", n-len(head))
	}

	cases := []struct {
		name      string
		d         Device
		allowHTTP bool
		err       string
	}{
		{"plain", base, false, ""},
		{"the longest address", with(func(d *Device) { d.Endpoint = address(maxURLLen) }), false, ""},
		{"a longer address", with(func(d *Device) { d.Endpoint = address(maxURLLen + 1) }), false, "endpoint: at most"},
		{"the longest label", with(func(d *Device) { d.Label = strings.Repeat("x", maxLabelLen) }), false, ""},
		{"a longer label", with(func(d *Device) { d.Label = strings.Repeat("x", maxLabelLen+1) }), false, "label: at most"},
		{"the longest cluster", with(func(d *Device) { d.Cluster = strings.Repeat("x", maxClusterLen) }), false, ""},
		{"a longer cluster", with(func(d *Device) { d.Cluster = strings.Repeat("x", maxClusterLen+1) }), false, "cluster: at most"},
		{"http refused", with(func(d *Device) { d.Endpoint = "http://ntfy.example/t" }), false, "plain http is refused"},
		{"http allowed", with(func(d *Device) { d.Endpoint = "http://ntfy.example/t" }), true, ""},
		{"http allowed, no host", with(func(d *Device) { d.Endpoint = "http:///t" }), true, "endpoint: no host"},
		{"another scheme is not plain http", with(func(d *Device) { d.Endpoint = "ftp://ntfy.example/t" }), false, "the scheme must be"},
	}

	for _, c := range cases {
		err := validateDevice(c.d, c.allowHTTP)
		if c.err == "" && err != nil || c.err != "" && (err == nil || !strings.Contains(err.Error(), c.err)) {
			t.Errorf("%s: %v, want %q", c.name, err, c.err)
		}
	}
}

// Quiet hours are written only when they change: each write is a Secret update.
func TestSetDeviceQuiet(t *testing.T) {
	night, day := QuietHours{Start: "22:00", End: "07:00", TZ: "UTC"}, QuietHours{Start: "12:00", End: "13:00", TZ: "UTC"}

	cases := []struct {
		name      string
		had, set  *QuietHours
		unchanged bool
	}{
		{"none to none", nil, nil, true},
		{"none to some", nil, &night, false},
		{"some to none", &night, nil, false},
		{"the same", &night, &QuietHours{Start: "22:00", End: "07:00", TZ: "UTC"}, true},
		{"others", &night, &day, false},
	}

	for _, c := range cases {
		s := State{Devices: []Device{{ID: "a"}, {ID: "p", Quiet: c.had}}}

		err := setDeviceQuiet(&s, "p", c.set)
		if errors.Is(err, errUnchanged) != c.unchanged || !c.unchanged && err != nil {
			t.Errorf("%s: %v", c.name, err)
		}

		if got := s.Devices[1].Quiet; (got == nil) != (c.set == nil) || got != nil && *got != *c.set {
			t.Errorf("%s: %+v, want %+v", c.name, got, c.set)
		}

		if s.Devices[0].Quiet != nil {
			t.Errorf("%s: another device changed", c.name)
		}
	}
}

func TestQuietWindowMinutes(t *testing.T) {
	day := QuietHours{Start: "08:15", End: "09:45", TZ: "UTC"}
	night := QuietHours{Start: "22:30", End: "06:10", TZ: "UTC"}

	for _, c := range []struct {
		quiet      QuietHours
		now, until string // until "" is outside the window
	}{
		{day, "08:14", ""}, {day, "08:15", "09:45"}, {day, "09:44", "09:45"}, {day, "09:45", ""},
		{night, "22:29", ""}, {night, "22:30", "06:10"}, {night, "06:09", "06:10"}, {night, "06:10", ""},
	} {
		w := must(c.quiet.Window())
		now := must(time.Parse("2006-01-02 15:04", "2026-06-01 "+c.now))

		until := w.Until(now)

		got := ""
		if !until.IsZero() {
			got = until.Format("15:04")
		}

		if got != c.until || got != "" && !until.After(now) {
			t.Errorf("%s-%s at %s: until %q, want %q", c.quiet.Start, c.quiet.End, c.now, until, c.until)
		}
	}
}

func TestForgetDropsOnlyThatDevice(t *testing.T) {
	d := newDedupe(func() time.Time { return testNow })
	alerts := []PushAlert{{Fingerprint: "a", Status: StatusFiring}}
	d.claim("p", alerts)
	d.claim("q", alerts)
	d.forget("p")

	if got := d.claim("p", alerts); len(got) != 1 {
		t.Error("a forgotten device still has its deliveries")
	}

	if got := d.claim("q", alerts); len(got) != 0 {
		t.Error("another device's deliveries were forgotten")
	}
}

// The queue takes a webhook whole, up to its last place, or not at all.
func TestEnqueueIsAllOrNothing(t *testing.T) {
	r := New(Options{})
	r.log = slog.New(slog.DiscardHandler)
	r.jobs = make(chan delivery, 3)
	devices := func(n int) []Device { return make([]Device, n) }

	if !r.enqueue(devices(1), nil) || len(r.jobs) != 1 {
		t.Fatalf("one of three: %d queued", len(r.jobs))
	}

	if r.enqueue(devices(3), nil) || len(r.jobs) != 1 {
		t.Errorf("three with two places left: %d queued", len(r.jobs))
	}

	if !r.enqueue(devices(2), nil) || len(r.jobs) != 3 {
		t.Errorf("two with two places left: %d queued", len(r.jobs))
	}
}

func TestCountsAndUrgency(t *testing.T) {
	alerts := []PushAlert{
		{Status: StatusFiring, Severity: SeverityCritical},
		{Status: StatusFiring, Severity: SeverityWarning},
		{Status: StatusResolved, Severity: SeverityCritical},
	}

	if firing, critical := counts(alerts); firing != 2 || critical != 1 {
		t.Errorf("%d firing, %d critical", firing, critical)
	}

	for _, c := range []struct {
		alerts         []PushAlert
		priority, tags string
	}{
		{alerts, "5", "rotating_light"},
		{alerts[1:], "3", "rotating_light"},
		{alerts[2:], "3", "white_check_mark"}, // a resolved critical alert is no emergency
	} {
		req, err := ntfyRequest(t.Context(), Device{Endpoint: "https://ntfy.example/t"}, c.alerts)
		if err != nil {
			t.Fatal(err)
		}

		if p, tags := req.Header.Get("Priority"), req.Header.Get("Tags"); p != c.priority || tags != c.tags {
			t.Errorf("%+v: priority %s, tags %s, want %s, %s", c.alerts, p, tags, c.priority, c.tags)
		}
	}
}

func TestPushStatus(t *testing.T) {
	for code, want := range map[int]string{200: "", 201: "", 299: "", 404: "gone", 410: "gone", 199: "error", 302: "error", 400: "error", 429: "error", 500: "error"} {
		got := ""

		_, err := pushStatus(&http.Response{StatusCode: code, Body: http.NoBody})
		switch {
		case errors.Is(err, errGone):
			got = "gone"
		case err != nil:
			got = "error"
		}

		if got != want {
			t.Errorf("%d: %q, want %q", code, got, want)
		}
	}
}

// Half a VAPID pair is replaced whole (the halves must match); a full one, which the paired
// phones subscribed with, never is.
func TestFillStateKeepsWholeKeyPairs(t *testing.T) {
	full, changed, err := fillState(State{})
	if err != nil || !changed {
		t.Fatalf("an empty state: changed %v, %v", changed, err)
	}

	if again, changed, err := fillState(full); err != nil || changed || again.VAPIDPrivateKey != full.VAPIDPrivateKey || again.VAPIDPublicKey != full.VAPIDPublicKey {
		t.Errorf("a full state was changed: %v, %v", changed, err)
	}

	for name, drop := range map[string]func(*State){
		"no private key": func(s *State) { s.VAPIDPrivateKey = "" },
		"no public key":  func(s *State) { s.VAPIDPublicKey = "" },
	} {
		half := full
		drop(&half)

		got, changed, err := fillState(half)
		if err != nil || !changed || got.VAPIDPrivateKey == "" || got.VAPIDPrivateKey == full.VAPIDPrivateKey || got.VAPIDPublicKey == "" || got.VAPIDPublicKey == full.VAPIDPublicKey {
			t.Errorf("%s: the pair was not replaced whole (changed %v, %v)", name, changed, err)
		}

		if got.PairingToken != full.PairingToken || got.WebhookToken != full.WebhookToken {
			t.Errorf("%s: the tokens changed too", name)
		}
	}
}
