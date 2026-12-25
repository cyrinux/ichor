package expr

import (
	"math"
	"math/big"
	"testing"
	"time"
)

func TestFormatBytes(t *testing.T) {
	for want, n := range map[string]float64{
		"0 B": 0, "1023 B": 1023, "1 KiB": 1024, "1.5 KiB": 1536, "-2 KiB": -2048, "1023.9 KiB": 1023.9 * 1024,
		// The unit is the one of the size as shown, never "1024 KiB".
		"1 MiB": 1<<20 - 1, "1 GiB": 1<<30 - 1, "-1 TiB": -(1<<40 - 1),
		"1 EiB": 1 << 60, "2048 EiB": 1 << 71,
	} {
		if got := formatBytes(n); got != want {
			t.Errorf("%v: %q, want %q", n, got, want)
		}
	}

	if got := formatBytes(1023.7); got != "1 KiB" {
		t.Errorf("1023.7: %q", got)
	}
}

// intArith is exact or says it is not: big.Int is the judge at every edge.
func TestIntArithOverflow(t *testing.T) {
	edges := []int64{math.MinInt64, math.MinInt64 + 1, math.MinInt64 / 2, -(1 << 32), -2, -1, 0, 1, 2, 1 << 32, math.MaxInt64 / 2, math.MaxInt64 - 1, math.MaxInt64}
	ops := map[string]func(z, x, y *big.Int) *big.Int{"+": (*big.Int).Add, "-": (*big.Int).Sub, "*": (*big.Int).Mul}

	for op, exact := range ops {
		for _, i := range edges {
			for _, j := range edges {
				want := exact(new(big.Int), big.NewInt(i), big.NewInt(j))

				got, ok := intArith(op, i, j)
				if ok != want.IsInt64() || ok && got != want.Int64() {
					t.Errorf("%d %s %d = %d, %v, want %s", i, op, j, got, ok, want)
				}
			}
		}
	}

	// Past int64 the result is a float, not a wrapped int.
	for _, op := range []string{"+", "*"} {
		if v, err := arith(op, int64(math.MaxInt64), int64(math.MaxInt64)); err != nil {
			t.Error(err)
		} else if f, ok := v.(float64); !ok || f < math.MaxInt64 {
			t.Errorf("max %s max = %v (%T)", op, v, v)
		}
	}

	if v, _ := arith("-", int64(math.MinInt64), int64(math.MaxInt64)); v != -math.Pow(2, 64) {
		t.Errorf("min - max = %v", v)
	}
}

func TestEqual(t *testing.T) {
	list, object := []any{1.0, "a"}, map[string]any{"a": 1.0}

	cases := []struct {
		a, b Value
		want bool
	}{
		{int64(1), 1.0, true},
		{0.5, 0.5, true},
		{int64(1) << 53, int64(1)<<53 + 1, false}, // equal as floats
		{int64(0), nil, false},
		{int64(0), "0", false},
		{int64(0), false, false},
		{nil, nil, true},
		{nil, "", false},
		{false, nil, false},
		{false, "", false},
		{false, false, true},
		{true, false, false},
		{"", nil, false},
		{"", int64(0), false},
		{"a", "a", true},
		{list, []any{int64(1), "a"}, true},
		{list, []any{1.0}, false},
		{list, []any{1.0, "b"}, false},
		{[]any{}, nil, false},
		{[]any{}, "", false},
		{object, map[string]any{"a": int64(1)}, true},
		{object, map[string]any{"b": 1.0}, false},
		{object, map[string]any{"a": 1.0, "b": 1.0}, false},
		{map[string]any{"a": nil}, map[string]any{"b": nil}, false},
		{map[string]any{}, nil, false},
	}

	for _, c := range cases {
		if got := equal(c.a, c.b); got != c.want {
			t.Errorf("%#v == %#v: %v, want %v", c.a, c.b, got, c.want)
		}
	}
}

func TestOrdered(t *testing.T) {
	nan := math.NaN()

	cases := []struct {
		a, b Value
		want string // the operators that hold
	}{
		{int64(1), int64(2), "< <="},
		{int64(2), 2.0, "<= >="},
		{2.5, int64(2), "> >="},
		{"a", "b", "< <="},
		{"b", "b", "<= >="},
		{"b", "a", "> >="},
		{int64(1), "2", ""},
		{"1", int64(2), ""},
		{nil, "", ""},
		{"", nil, ""},
		{nil, nil, ""},
		{nan, 1.0, ""},
		{1.0, nan, ""},
	}

	for _, c := range cases {
		var got string

		for _, op := range []string{"<", "<=", ">", ">="} {
			if ordered(op, c.a, c.b) {
				if got != "" {
					got += " "
				}

				got += op
			}
		}

		if got != c.want {
			t.Errorf("%v and %v: %q hold, want %q", c.a, c.b, got, c.want)
		}
	}
}

func TestContains(t *testing.T) {
	cases := []struct {
		haystack, needle Value
		want             bool
	}{
		{[]any{1.0, "a"}, int64(1), true},
		{[]any{1.0, "a"}, "b", false},
		{map[string]any{"a": nil}, "a", true},
		{map[string]any{"a": nil}, "b", false},
		{map[string]any{"": 1}, int64(0), false}, // not a key, whatever the empty key holds
		{"abc", "bc", true},
		{"abc", "x", false},
		{"abc", int64(0), false}, // not a string, not the empty one
		{nil, nil, false},
	}

	for _, c := range cases {
		if got := contains(c.haystack, c.needle); got != c.want {
			t.Errorf("%#v in %#v: %v, want %v", c.needle, c.haystack, got, c.want)
		}
	}
}

func TestNumberLiterals(t *testing.T) {
	for src, want := range map[string]Value{
		"0": int64(0), "42": int64(42), "0.5": 0.5, "10.25": 10.25,
		"1e3": 1e3, "1E3": 1e3, "1e+3": 1e3, "2e-3": 2e-3, "1.5e2": 1.5e2,
		"9223372036854775807": int64(math.MaxInt64), "1e3 + 1": int64(1001), "7-2": int64(5),
	} {
		n, err := Parse(src)
		if err != nil {
			t.Errorf("%s: %v", src, err)

			continue
		}

		if got, err := n.Eval(Env{}); err != nil || !equal(got, want) {
			t.Errorf("%s = %v, %v, want %v", src, got, err, want)
		}
	}

	for _, src := range []string{"9223372036854775808", "1e", "1e+", "1e999", "1."} {
		if _, err := Parse(src); err == nil {
			t.Errorf("%s: no error", src)
		}
	}
}

func TestIntBounds(t *testing.T) {
	for _, c := range []struct {
		in   Value
		want Value
	}{
		{2.9, int64(2)}, {-2.9, int64(-2)},
		{math.Pow(2, 63), nil}, {-math.Pow(2, 63), int64(math.MinInt64)}, {-math.Pow(2, 64), nil}, {math.NaN(), nil},
	} {
		if got, err := fnInt(Ctx{}, []Value{c.in}); err != nil || got != c.want {
			t.Errorf("int(%v) = %v, %v, want %v", c.in, got, err, c.want)
		}
	}
}

func TestRelativeTimeBoundaries(t *testing.T) {
	now := time.UnixMilli(1_800_000_000_000)

	for _, c := range []struct {
		ago  time.Duration
		want string
	}{
		{0, "now"},
		{44 * time.Second, "now"},
		{45 * time.Second, "1m ago"},
		{59 * time.Minute, "59m ago"},
		{time.Hour, "1h ago"},
		{47 * time.Hour, "47h ago"},
		{48 * time.Hour, "2d ago"},
		{-44 * time.Second, "now"},
		{-45 * time.Second, "in 1m"},
		{-3 * time.Hour, "in 3h"},
	} {
		if got, err := fnRelativeTime(Ctx{Now: now}, []Value{now.Add(-c.ago).UnixMilli()}); err != nil || got != c.want {
			t.Errorf("%s ago: %v, %v, want %s", c.ago, got, err, c.want)
		}
	}
}

// A template's hole ends at the first "}}" outside the expression's strings.
func TestTemplateHolesEndOutsideStrings(t *testing.T) {
	for src, want := range map[string]string{
		`{{ "}}" }}!`: "}}!", `{{ '}}' }}!`: "}}!",
		`{{ "'}}" }}!`: "'}}!", `{{ '"}}' }}!`: `"}}!`,
		`{{ "\"}}" }}!`: `"}}!`, `{{ "\\" }}}}`: `\}}`,
		`{{ 1 }}`: "1", `{{1}}{{2}}`: "12",
	} {
		tpl, err := ParseTemplate(src)
		if err != nil {
			t.Errorf("%s: %v", src, err)

			continue
		}

		if got, err := tpl.Render(Env{}); err != nil || got != want {
			t.Errorf("%s = %q, %v, want %q", src, got, err, want)
		}
	}

	for _, src := range []string{"{{ 1 }", `{{ "}}`, "{{"} {
		if _, err := ParseTemplate(src); err == nil {
			t.Errorf("%s: no error", src)
		}
	}
}

func TestStaticTypes(t *testing.T) {
	problem := func(src string) string {
		n, err := Parse(src)
		if err != nil {
			t.Fatalf("%s: %v", src, err)
		}

		for _, p := range n.Check(Scope{}) {
			return p.Message
		}

		return ""
	}

	for _, src := range []string{
		`now + 1`, `-now`, `health + "x"`, `"a" + "b"`, `-$.a`, `-null`, `$.a - 1`, `null + "x"`,
		`split("a", ",") + split("b", ",")`, `($.a ? 1 : "x") + 1`,
	} {
		if got := problem(src); got != "" {
			t.Errorf("%s: %s", src, got)
		}
	}

	for src, want := range map[string]string{
		`now + "x"`:             "cannot apply + to number and string",
		`-health`:               "cannot negate a string",
		`"a" - "b"`:             "cannot apply - to string and string",
		`split("a", ",") * 2`:   "cannot apply * to list and number",
		`true + true`:           "cannot apply + to bool and bool",
		`(true ? 1 : 2) + "x"`:  "cannot apply + to number and string",
		`($.a - 1) + "x"`:       "cannot apply + to number and string",
		`split("a", ",") + "x"`: "cannot apply + to list and string",
		`("a" + "b") * 2`:       "cannot apply * to string and number",
		`-(split("a", ","))`:    "cannot negate a list",
		`-(1 == 1)`:             "cannot negate a bool",
		`(1 + 2) + "x"`:         "cannot apply + to number and string",
		`(!$.a) * 2`:            "cannot apply * to bool and number",
	} {
		if got := problem(src); got != want {
			t.Errorf("%s: %q, want %q", src, got, want)
		}
	}
}
