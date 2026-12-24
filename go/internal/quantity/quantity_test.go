package quantity

import (
	"math"
	"testing"
)

func TestParse(t *testing.T) {
	for in, want := range map[string]float64{
		"0": 0, "2": 2, " 1.5 ": 1.5, "-3": -3, "1e3": 1000,
		"250m": 0.25, "3u": 3e-6, "5n": 5e-9,
		"1Ki": 1024, "2Mi": 2 << 20, "2Gi": 2 << 30, "1Ti": 1 << 40, "1Pi": 1 << 50, "1Ei": 1 << 60,
		"1k": 1e3, "1M": 1e6, "1G": 1e9, "1T": 1e12, "1P": 1e15, "1E": 1e18,
	} {
		if got, ok := Parse(in); !ok || math.Abs(got-want) > math.Abs(want)*1e-12 {
			t.Errorf("%q: %v, %v, want %v", in, got, ok, want)
		}
	}

	for _, in := range []string{"", " ", "Gi", "m", "x", "1 Gi x", "NaN", "Inf", "-Inf", "1KiB"} {
		if got, ok := Parse(in); ok {
			t.Errorf("%q: %v, want no quantity", in, got)
		}
	}
}
