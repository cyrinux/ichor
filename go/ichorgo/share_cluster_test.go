package ichorgo

import (
	"crypto/rand"
	"encoding/base64"
	"encoding/json"
	"strings"
	"testing"
)

func TestExportTalosContext(t *testing.T) {
	out, err := ExportTalosContext(mergeStored, "lab")
	if err != nil {
		t.Fatal(err)
	}

	cfg := mustConfig(t, out)
	if cfg.Context != "lab" || len(cfg.Contexts) != 1 || cfg.Contexts["lab"].Key != "bGFiLWtleQ==" {
		t.Fatalf("export = %+v", cfg)
	}

	if strings.Contains(out, "b2xkLWtleQ==") {
		t.Fatal("another context's key is in the export")
	}

	if _, err := ExportTalosContext(mergeStored, "missing"); err == nil {
		t.Fatal("missing context accepted")
	}
}

func TestKeepTalosContexts(t *testing.T) {
	out, err := KeepTalosContexts(mergeStored, `["lab"]`)
	if err != nil {
		t.Fatal(err)
	}

	cfg := mustConfig(t, out)
	if cfg.Context != "lab" || len(cfg.Contexts) != 1 {
		t.Fatalf("kept = %+v", cfg)
	}

	// Every context kept: the config is the same one.
	out, err = KeepTalosContexts(mergeStored, `["prod","lab"]`)
	if err != nil {
		t.Fatal(err)
	}

	if cfg := mustConfig(t, out); cfg.Context != "prod" || len(cfg.Contexts) != 2 {
		t.Fatalf("all kept = %+v", cfg)
	}

	for _, names := range []string{`[]`, `["kube-only"]`} {
		if out, err := KeepTalosContexts(mergeStored, names); err != nil || out != "" {
			t.Fatalf("%s: %q, %v", names, out, err)
		}
	}

	if out, err := KeepTalosContexts("", `["prod"]`); err != nil || out != "" {
		t.Fatalf("no talosconfig: %q, %v", out, err)
	}

	if _, err := KeepTalosContexts(mergeStored, `prod`); err == nil {
		t.Fatal("names that are no JSON list accepted")
	}
}

func TestKeepKubeContexts(t *testing.T) {
	added := testKubeconfigAllAuth(t)

	stored, err := MergeKubeconfig("", "", added, skipChoices(t, added, "cert", "sa"))
	if err != nil {
		t.Fatal(err)
	}

	out, err := KeepKubeContexts(stored, `["sa","prod"]`)
	if err != nil {
		t.Fatal(err)
	}

	if s := parseKubeSummary(t, out); len(s.Contexts) != 1 || s.Contexts[0].Name != "sa" {
		t.Fatalf("kept %+v", s.Contexts)
	}

	if out, err := KeepKubeContexts(stored, `["prod"]`); err != nil || out != "" {
		t.Fatalf("none kept: %q, %v", out, err)
	}

	if out, err := KeepKubeContexts("", `["sa"]`); err != nil || out != "" {
		t.Fatalf("no kubeconfig: %q, %v", out, err)
	}
}

func shareCodes(t *testing.T, config string) []string {
	t.Helper()

	out, err := QRShareCodes(config)
	if err != nil {
		t.Fatal(err)
	}

	var codes []string
	if err := json.Unmarshal([]byte(out), &codes); err != nil {
		t.Fatal(err)
	}

	return codes
}

func TestQRShareCodesOneCode(t *testing.T) {
	codes := shareCodes(t, mergeGenerated)
	if len(codes) != 1 || !strings.HasPrefix(codes[0], importTextPrefix) {
		t.Fatalf("codes = %v", codes)
	}

	// What the other phone's scanner does with it.
	got, err := DecodeImportText(codes[0])
	if err != nil || got != mergeGenerated {
		t.Fatalf("decoded %q, %v", got, err)
	}

	if again := shareCodes(t, mergeGenerated); again[0] != codes[0] {
		t.Fatal("the same config gave other codes")
	}
}

func TestQRShareCodesParts(t *testing.T) {
	// A key does not compress: random-looking base64 makes the config take several codes.
	raw := make([]byte, 3000)
	if _, err := rand.Read(raw); err != nil {
		t.Fatal(err)
	}

	key := base64.StdEncoding.EncodeToString(raw)
	config := "context: big\ncontexts:\n  big:\n    endpoints: [10.0.0.1]\n    ca: bGFiLWNh\n    crt: bGFiLWNydA==\n    key: " + key + "\n"

	codes := shareCodes(t, config)
	if len(codes) < 2 {
		t.Fatalf("%d code(s)", len(codes))
	}

	// Scanned in any order, the parts join into the config.
	parts := make([]json.RawMessage, 0, len(codes))

	for i := len(codes) - 1; i >= 0; i-- {
		if len(codes[i]) > qrShareChunk+len("ichor:16/16:") {
			t.Fatalf("code %d is %d characters", i+1, len(codes[i]))
		}

		part, err := QRPart(codes[i])
		if err != nil || part == "" {
			t.Fatalf("part %d: %q, %v", i+1, part, err)
		}

		parts = append(parts, json.RawMessage(part))
	}

	joined, err := json.Marshal(parts)
	if err != nil {
		t.Fatal(err)
	}

	text, err := QRPartsJoin(string(joined))
	if err != nil {
		t.Fatal(err)
	}

	if got, err := DecodeImportText(text); err != nil || got != config {
		t.Fatalf("joined config differs: %v", err)
	}
}

func TestQRShareCodesRefusesNonConfig(t *testing.T) {
	if _, err := QRShareCodes("hello"); err == nil {
		t.Fatal("non-config accepted")
	}

	if parts := qrShareParts(strings.Repeat("A", qrShareChunk*qrPartsMax+1)); parts != nil {
		t.Fatalf("%d parts", len(parts))
	}
}
