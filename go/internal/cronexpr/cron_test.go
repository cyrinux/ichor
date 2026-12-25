package cronexpr

import (
	"fmt"
	"testing"
	"time"
	_ "time/tzdata"
)

// clockChanges are the 2026 days a zone's clock moves, west and east of UTC, at midnight
// (Havana, Santiago, Cairo), by half an hour (Lord Howe) and by two (Troll).
var clockChanges = map[string][]string{
	"America/New_York":    {"2026-03-08", "2026-11-01"},
	"America/Havana":      {"2026-03-08", "2026-11-01"},
	"America/Santiago":    {"2026-04-05", "2026-09-06"},
	"Europe/Paris":        {"2026-03-29", "2026-10-25"},
	"Africa/Cairo":        {"2026-04-24", "2026-10-30"},
	"Australia/Lord_Howe": {"2026-04-05", "2026-10-04"},
	"Antarctica/Troll":    {"2026-03-29", "2026-10-25"},
	"Asia/Kolkata":        {"2026-03-08"}, // no change, and not a whole hour from UTC
}

func parse(t *testing.T, spec string) Schedule {
	t.Helper()

	s, err := Parse(spec)
	if err != nil {
		t.Fatal(err)
	}

	return s
}

// within fails the test, instead of hanging it, when f does not return.
func within(t *testing.T, what string, f func() time.Time) time.Time {
	t.Helper()

	done := make(chan time.Time, 1)
	go func() { done <- f() }()

	select {
	case got := <-done:
		return got
	case <-time.After(2 * time.Second):
		t.Fatalf("%s does not return", what)

		return time.Time{}
	}
}

// scan is the slow and obvious search Next and Prev must agree with: every minute, one by one.
func scan(s Schedule, from time.Time, step time.Duration) time.Time {
	t := from.Truncate(time.Minute)
	if step > 0 || !t.Before(from) {
		t = t.Add(step)
	}

	for range 9 * 24 * 60 {
		if s.month&(1<<uint(t.Month())) != 0 && s.dayMatches(t) && s.hour&(1<<uint(t.Hour())) != 0 && s.minute&(1<<uint(t.Minute())) != 0 {
			return t
		}

		t = t.Add(step)
	}

	return time.Time{}
}

func TestNextAndPrevAcrossClockChanges(t *testing.T) {
	specs := []string{"0 5 * * *", "30 2 * * *", "0 0 * * *", "15 1 * * *", "45 23 * * *", "*/20 * * * *", "30 23 * * 6", "0 4 * * 0", "0 0 * * 1"}

	for zone, days := range clockChanges {
		loc, err := time.LoadLocation(zone)
		if err != nil {
			t.Fatal(err)
		}

		for _, day := range days {
			noon, err := time.ParseInLocation("2006-01-02 15:04", day+" 12:00", loc)
			if err != nil {
				t.Fatal(err)
			}

			for _, spec := range specs {
				s := parse(t, spec)

				// Every 55 minutes of the day and a half around the change.
				for from := noon.Add(-24 * time.Hour); from.Before(noon.Add(12 * time.Hour)); from = from.Add(55 * time.Minute) {
					what := fmt.Sprintf("%s %q from %s", zone, spec, from)

					if got, want := within(t, "Next, "+what, func() time.Time { return s.Next(from) }), scan(s, from, time.Minute); !got.Equal(want) {
						t.Fatalf("Next, %s: %s, want %s", what, got, want)
					}

					if got, want := within(t, "Prev, "+what, func() time.Time { return s.Prev(from) }), scan(s, from, -time.Minute); !got.Equal(want) {
						t.Fatalf("Prev, %s: %s, want %s", what, got, want)
					}
				}
			}
		}
	}
}

// Next and Prev are strict: a run at from itself is neither, one a second away is.
func TestNextAndPrevAreStrict(t *testing.T) {
	s := parse(t, "30 12 * * *")
	run := time.Date(2026, 10, 3, 12, 30, 0, 0, time.UTC)

	cases := []struct {
		name       string
		from       time.Time
		next, prev time.Time
	}{
		{"at the run", run, run.AddDate(0, 0, 1), run.AddDate(0, 0, -1)},
		{"a second before", run.Add(-time.Second), run, run.AddDate(0, 0, -1)},
		{"a second after", run.Add(time.Second), run.AddDate(0, 0, 1), run},
	}

	for _, c := range cases {
		if got := s.Next(c.from); !got.Equal(c.next) {
			t.Errorf("%s: next %s, want %s", c.name, got, c.next)
		}

		if got := s.Prev(c.from); !got.Equal(c.prev) {
			t.Errorf("%s: prev %s, want %s", c.name, got, c.prev)
		}
	}
}

func TestLongSearches(t *testing.T) {
	from := time.Date(2026, 6, 15, 0, 0, 0, 0, time.UTC)

	leap := parse(t, "0 0 29 2 *")
	if got, want := within(t, "Next", func() time.Time { return leap.Next(from) }), time.Date(2028, 2, 29, 0, 0, 0, 0, time.UTC); !got.Equal(want) {
		t.Errorf("next leap day: %s, want %s", got, want)
	}

	if got, want := within(t, "Prev", func() time.Time { return leap.Prev(from) }), time.Date(2024, 2, 29, 0, 0, 0, 0, time.UTC); !got.Equal(want) {
		t.Errorf("previous leap day: %s, want %s", got, want)
	}

	never := parse(t, "0 0 31 2 *")
	if n, p := never.Next(from), never.Prev(from); !n.IsZero() || !p.IsZero() {
		t.Errorf("Feb 31: next %s, prev %s", n, p)
	}
}

// TestParseFields reads each field's bounds, names, ranges and steps as a set of values.
func TestParseFields(t *testing.T) {
	bits := func(values ...int) uint64 {
		var b uint64
		for _, v := range values {
			b |= 1 << v
		}

		return b
	}

	cases := []struct {
		field string
		f     cronField
		want  uint64
	}{
		{"0,59", cronMinute, bits(0, 59)},
		{"0,23", cronHour, bits(0, 23)},
		{"1,31", cronDom, bits(1, 31)},
		{"JAN,dec", cronMonth, bits(1, 12)},
		{"SUN,Sat", cronDow, bits(0, 6)},
		{"3-3", cronHour, bits(3)},
		{"20/2", cronHour, bits(20, 22)},
		{"1-6/3", cronHour, bits(1, 4)},
		{"*/30", cronMinute, bits(0, 30)},
		{"?/12", cronHour, bits(0, 12)},
	}

	for _, c := range cases {
		if got, err := parseCronField(c.field, c.f); err != nil || got != c.want {
			t.Errorf("%q: %b, %v, want %b", c.field, got, err, c.want)
		}
	}

	for _, spec := range []string{"60 * * * *", "* 24 * * *", "* * 0 * *", "* * 32 * *", "* * * 0 *", "* * * 13 *", "* * * * 8", "*/0 * * * *", "*/-1 * * * *", "5-1 * * * *", "-1 * * * *", "1-x * * * *", "@every 5m"} {
		if _, err := Parse(spec); err == nil {
			t.Errorf("%q: no error", spec)
		}
	}
}

// Both days restricted: either runs. A step of 1 restricts nothing, a larger one does.
func TestEitherDay(t *testing.T) {
	for spec, want := range map[string]bool{
		"0 0 13 * 5": true, "0 0 */2 * 5": true, "0 0 13 * */2": true,
		"0 0 * * 5": false, "0 0 13 * *": false, "0 0 ? * 5": false, "0 0 */1 * 5": false, "0 0 1,* * 5": false,
	} {
		if got := parse(t, spec).eitherDay; got != want {
			t.Errorf("%q: either day %v, want %v", spec, got, want)
		}
	}
}
