package ichorgo

import "testing"

// The demo runs Talos 1.15: every node reports its disk's SMART health.
func TestDemoNodeDiskHealthOnTalos115(t *testing.T) {
	withDataDir(t)

	demo, err := DemoConfig()
	if err != nil {
		t.Fatal(err)
	}

	for _, node := range []string{"192.0.2.10", "192.0.2.20"} {
		out, err := NodeDiskHealth(demo, "", node)
		got := decodeJSON[diskHealth](t, out, err)

		if !got.Supported || got.Reason != "" || len(got.Disks) != 1 {
			t.Fatalf("%s: %+v", node, got)
		}

		d := got.Disks[0]
		if d.Healthy == nil || !*d.Healthy || d.TemperatureC == nil || d.WearPercent == nil || d.Device != "nvme0n1" {
			t.Errorf("%s disk: %+v", node, d)
		}
	}
}
