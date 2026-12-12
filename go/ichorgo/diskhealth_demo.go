package ichorgo

// demoDiskHealth is the SMART health of a demo node's one disk (the "Demo NVMe" NodeHardware
// lists): the demo runs Talos 1.15 with SMART collection on, every disk healthy, the wear and
// hours varying a little from node to node so the rows do not look copied.
func demoDiskHealth(n nodeOverview) diskHealth {
	seed := int64(0)
	for _, r := range n.Hostname {
		seed += int64(r)
	}

	return diskHealth{
		Supported: true,
		Disks: []diskSMART{{
			Device: "nvme0n1", Model: "Demo NVMe", Serial: "DEMO-" + n.Hostname, Healthy: new(true), Type: "nvme",
			PowerState:   "active",
			TemperatureC: new(38 + seed%7), PowerOnHours: new(8200 + seed%900), PowerCycles: new(40 + seed%25),
			WearPercent:      new(3 + seed%5),
			CriticalWarnings: []string{},
			Attributes:       []smartAttr{},
		}},
	}
}
