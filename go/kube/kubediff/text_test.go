package kubediff

import (
	"math/rand/v2"
	"slices"
	"strings"
	"testing"
)

// lcsLength is the longest common subsequence by its definition, the least kept lines a
// minimal diff may have.
func lcsLength(a, b []string) int {
	if len(a) == 0 || len(b) == 0 {
		return 0
	}

	if a[0] == b[0] {
		return 1 + lcsLength(a[1:], b[1:])
	}

	return max(lcsLength(a[1:], b), lcsLength(a, b[1:]))
}

// A line diff read back gives both texts, and keeps as many lines as can be.
func TestDiffLinesIsExactAndMinimal(t *testing.T) {
	rng := rand.New(rand.NewPCG(1, 2)) //nolint:gosec // reproducible inputs
	text := func() []string {
		out := make([]string, rng.IntN(9))
		for i := range out {
			out[i] = string(rune('a' + rng.IntN(3)))
		}

		return out
	}

	for range 2000 {
		a, b := text(), text()

		var from, to []string

		kept := 0

		for _, op := range diffLines(a, b) {
			if op.kind != '+' {
				from = append(from, op.line)
			}

			if op.kind != '-' {
				to = append(to, op.line)
			}

			if op.kind == ' ' {
				kept++
			}
		}

		if !slices.Equal(from, a) || !slices.Equal(to, b) {
			t.Fatalf("%q → %q reads back as %q → %q", a, b, from, to)
		}

		if want := lcsLength(a, b); kept != want {
			t.Fatalf("%q → %q keeps %d lines, want %d", a, b, kept, want)
		}
	}
}

// Changes with up to six unchanged lines between them share a hunk (three of context each);
// seven split it.
func TestHunksMergeWithinTheirContext(t *testing.T) {
	for gap, want := range map[int]int{5: 1, 6: 1, 7: 2, 8: 2} {
		same := strings.Repeat("same\n", gap)

		d := Unified("a\n"+same+"b\n", "A\n"+same+"B\n", "live", "wanted")
		if got := strings.Count(d, "@@ -"); got != want {
			t.Errorf("%d lines apart: %d hunks, want %d\n%s", gap, got, want, d)
		}
	}
}
