package ichorgo

import (
	"cmp"
	"context"
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"slices"
	"strconv"
	"strings"
	"time"
	"unicode"
)

// A Talos image of the cluster's schematic at OVHcloud Public Cloud, made from the phone. The
// image service takes no compressed image, and an import needs OpenStack user credentials, so the
// run takes the Hetzner run's route: a throwaway Debian instance is put in rescue mode, the rescue
// system downloads the Image Factory's OpenStack image and writes it to the instance's own disk
// over SSH (the phone moves no image bytes), and the stopped instance becomes a snapshot the create
// card lists. Billable: the smallest instance for a few minutes, then the snapshot's storage.
// Every path ends in cleanup; the steps are in cloud_ovh_image_steps.go.
//
// Written from the API schema, not from a live run: what is not documented (the status names
// around rescue mode, which device is the instance's disk in rescue, the rescue system's tools) is
// checked, and the run stops with what it saw rather than guessing.

const (
	ovhImageTimeout        = 45 * time.Minute
	ovhImageStatusWait     = 10 * time.Minute
	ovhImageSnapshotWait   = 20 * time.Minute
	ovhImageCleanupTimeout = 3 * time.Minute
	ovhImageAuditAction    = "ovh-image"

	// ovhImageMinDiskGB holds the unpacked openstack-amd64.raw (under 2 GB) with room to spare.
	ovhImageMinDiskGB  = 10
	ovhImageHelperOS   = "Debian"
	ovhImageNameMax    = 255
	ovhSchematicShown  = 12
	ovhImageHelperName = "ichor-image-"
)

// ovhImageSpec is StartOVHImage's specJSON. The image URL is never in it: it comes from the
// template's schematic and version.
type ovhImageSpec struct {
	TemplateNode string `json:"templateNode"`
	Region       string `json:"region"`
	FlavorID     string `json:"flavorId"`
	Name         string `json:"name"`
}

type ovhImageResult struct {
	ImageID string  `json:"imageId"`
	Name    string  `json:"name"`
	Region  string  `json:"region"`
	SizeGB  float64 `json:"sizeGB"`
	Created string  `json:"created"`
}

type ovhImageCost struct {
	Flavor   string `json:"flavor"`
	Hourly   string `json:"hourly"`
	Currency string `json:"currency"`
	Region   string `json:"region"`
}

// ovhAPISnapshot is a snapshot of the project, as far as it is read.
type ovhAPISnapshot struct {
	ID           string  `json:"id"`
	Name         string  `json:"name"`
	Region       string  `json:"region"`
	Status       string  `json:"status"`
	Size         float64 `json:"size"`
	CreationDate string  `json:"creationDate"`
}

// StartOVHImage makes a Talos snapshot for the template's version and schematic in the account's
// project and region: creating → rescue → writing → snapshot → cleanup → done. specJSON:
// {"templateNode","region","flavorId","name"}; templateNode "" takes the first member that
// answers, flavorId "" the cheapest available Linux flavor of the region with a disk of at least
// 10 GB, name "" talos-<version>-<schematic12>. credJSON: as OVHTest's. OnDone's first argument
// is the result JSON: {"imageId","name","region","sizeGB","created"}. Refused before any write: a
// template whose schematic cannot be read, no region, a flavor that does not fit, a name a
// snapshot of the region already has. Cancel, or any failure, deletes the helper instance and an
// unfinished snapshot of this run, and the message names what could not be deleted. Nothing of the
// cluster is written. Refused on the demo; recorded in the activity log as ovh-image. Billable:
// the app shows OVHImageEstimate first.
func StartOVHImage(configYAML, contextName, credJSON, specJSON string, listener JoinListener) *JoinRun {
	var spec ovhImageSpec

	specErr := json.Unmarshal([]byte(specJSON), &spec)
	if specErr != nil {
		specErr = errors.New("invalid image request")
	}

	contextName, spec.TemplateNode = unmaskTarget(configYAML, contextName, strings.TrimSpace(spec.TemplateNode))

	listener = maskedJoinListener{listener}

	r := &ovhImageRun{
		config: configYAML, context: contextName, credJSON: credJSON, spec: spec, specErr: specErr,
		listener: listener, poll: ovhPollInterval, statusWait: ovhImageStatusWait, snapshotWait: ovhImageSnapshotWait,
		ssh: newHetznerSSH(),
	}

	return r.start(ovhImageTimeout)
}

// ovhImageRun is one run of StartOVHImage.
type ovhImageRun struct {
	config, context string
	credJSON        string
	spec            ovhImageSpec
	specErr         error
	listener        JoinListener
	poll            time.Duration
	statusWait      time.Duration
	snapshotWait    time.Duration
	ssh             hetznerSSH

	client *ovhClient
	target bootTarget
	flavor ovhFlavor
	helper string // the Debian image the helper starts from
	runID  string
	name   string
	result ovhImageResult

	// What this run created ("" before), whether the instance's create got no clear answer, and
	// whether the snapshot was asked for (only then is one of the run's name looked for).
	instanceID, imageID            string
	instancePosted, snapshotPosted bool
}

func (r *ovhImageRun) start(timeout time.Duration) *JoinRun {
	run := func(ctx context.Context) error { return r.run(ctx, timeout) }
	done := func() (any, string) { return r.result, "snapshot " + r.result.Name + " is ready in " + r.result.Region }

	return startCloudImageRun(r.config, r.context, r.listener, r.auditAction, timeout, run, done, r.emit)
}

func (r *ovhImageRun) auditAction() auditAction {
	params := fmt.Sprintf("region=%s flavor=%s version=%s", r.spec.Region, cmp.Or(r.flavor.Name, r.spec.FlavorID), r.target.version)
	if r.imageID != "" {
		params += " image=" + r.imageID
	}

	return auditAction{Action: ovhImageAuditAction, Node: r.spec.TemplateNode, Params: params}
}

func (r *ovhImageRun) emit(phase, message string) {
	emitJSON(joinProgress{Phase: phase, Message: message, At: time.Now().UnixMilli()}, r.listener.OnProgress)
}

func (r *ovhImageRun) run(ctx context.Context, timeout time.Duration) error {
	if r.specErr != nil {
		return r.specErr
	}

	if isTalosDemoContext(r.config, r.context) {
		return errDemoUnavailable
	}

	if err := r.prepare(ctx); err != nil {
		return err
	}

	err := r.make(ctx)

	switch {
	case err == nil:
	case errors.Is(ctx.Err(), context.DeadlineExceeded):
		err = fmt.Errorf("the snapshot was not ready within %s", timeout)
	case ctx.Err() != nil:
		err = errors.New("stopped")
	}

	return r.cleanup(err)
}

// prepare checks everything that can be refused before a write.
func (r *ovhImageRun) prepare(ctx context.Context) error {
	if r.spec.Region = strings.TrimSpace(r.spec.Region); r.spec.Region == "" {
		return errors.New("pick a region")
	}

	client, err := newOVHClient(r.credJSON)
	if err != nil {
		return err
	}

	r.client = client

	if _, err := client.pickProject(ctx); err != nil {
		return err
	}

	media, err := cloudImageMedia(r.config, r.context, r.spec.TemplateNode)
	if err != nil {
		return err
	}

	for _, warning := range media.Warnings {
		r.emit(cloudPhaseCreating, warning)
	}

	r.target = media.target()
	r.target.secureBoot = false
	// Public Cloud instances are x86: the image is for the instance, whatever the template runs.
	r.target.arch = bootArchAMD64
	r.spec.TemplateNode = media.TemplateNode

	if r.flavor, _, err = client.imageFlavor(ctx, r.spec.Region, strings.TrimSpace(r.spec.FlavorID)); err != nil {
		return err
	}

	if r.helper, err = client.helperImage(ctx, r.spec.Region); err != nil {
		return err
	}

	if err := r.checkName(ctx); err != nil {
		return err
	}

	id := make([]byte, 8)
	if _, err := rand.Read(id); err != nil {
		return err
	}

	r.runID = hex.EncodeToString(id)

	return nil
}

// imageFlavor is id when it fits, else the cheapest available Linux flavor of the region with a
// disk of ovhImageMinDiskGB (the smallest one when the catalog does not answer); with its hourly
// price ("" without the catalog) and the catalog's currency.
func (c *ovhClient) imageFlavor(ctx context.Context, region, id string) (ovhFlavor, ovhImageCost, error) {
	var flavors []ovhAPIFlavor
	if err := c.do(ctx, http.MethodGet, c.path("/flavor?region="+url.QueryEscape(region)), nil, &flavors); err != nil {
		return ovhFlavor{}, ovhImageCost{}, err
	}

	fits := func(f ovhAPIFlavor) bool {
		return f.Available && f.OSType == ovhOSLinux && f.Disk >= ovhImageMinDiskGB && (f.Region == "" || f.Region == region)
	}

	if id != "" {
		i := slices.IndexFunc(flavors, func(f ovhAPIFlavor) bool { return f.ID == id })

		switch {
		case i < 0 || !flavors[i].Available:
			return ovhFlavor{}, ovhImageCost{}, fmt.Errorf("this flavor cannot be ordered in %s: pick another", region)
		case !fits(flavors[i]):
			return ovhFlavor{}, ovhImageCost{}, fmt.Errorf("%s cannot run the helper (a Linux flavor with a disk of %d GB or more): pick another", flavors[i].Name, ovhImageMinDiskGB)
		}
	}

	currency, prices := c.catalog(ctx)

	// ovhFlavors sorts by size: without prices the first is the smallest.
	usable := ovhFlavors(slices.DeleteFunc(flavors, func(f ovhAPIFlavor) bool { return !fits(f) || (id != "" && f.ID != id) }), prices)
	if len(usable) == 0 {
		return ovhFlavor{}, ovhImageCost{}, fmt.Errorf("no Linux flavor in %s with a disk of %d GB or more can run the helper: pick another region", region, ovhImageMinDiskGB)
	}

	best := usable[0]

	for _, f := range usable[1:] {
		if f.Hourly != "" && (best.Hourly == "" || ovhCheaper(f.Hourly, best.Hourly)) {
			best = f
		}
	}

	if best.Hourly == "" {
		currency = ""
	}

	return best, ovhImageCost{Flavor: best.Name, Hourly: best.Hourly, Currency: currency, Region: region}, nil
}

func ovhCheaper(a, b string) bool {
	x, errA := strconv.ParseFloat(a, 64)
	y, errB := strconv.ParseFloat(b, 64)

	return errA == nil && errB == nil && x < y
}

// helperImage is the newest public Debian image of the region. No id is hard-coded: they differ
// per region and per release, and the helper's system is overwritten anyway.
func (c *ovhClient) helperImage(ctx context.Context, region string) (string, error) {
	var images []struct {
		ovhAPIImage

		CreationDate string `json:"creationDate"`
	}

	query := "?osType=" + ovhOSLinux + "&region=" + url.QueryEscape(region)
	if err := c.do(ctx, http.MethodGet, c.path("/image"+query), nil, &images); err != nil {
		return "", err
	}

	best, bestDate := "", ""

	for _, i := range images {
		usable := strings.HasPrefix(i.Name, ovhImageHelperOS) && i.Visibility != "private" &&
			(i.Status == "" || i.Status == "active") && (i.Region == "" || i.Region == region)
		if usable && (best == "" || i.CreationDate > bestDate) {
			best, bestDate = i.ID, i.CreationDate
		}
	}

	if best == "" {
		return "", fmt.Errorf("no public Debian image in %s to start the helper from: pick another region", region)
	}

	return best, nil
}

// snapshots lists the project's snapshots of a region.
func (c *ovhClient) snapshots(ctx context.Context, region string) ([]ovhAPISnapshot, error) {
	var out []ovhAPISnapshot

	err := c.do(ctx, http.MethodGet, c.path("/snapshot?region="+url.QueryEscape(region)), nil, &out)

	return out, err
}

// checkName refuses a name a snapshot of the region already has, or one that is not a name.
func (r *ovhImageRun) checkName(ctx context.Context) error {
	schematic := r.target.schematic
	r.name = strings.TrimSpace(r.spec.Name)

	if r.name == "" {
		r.name = "talos-" + r.target.version + "-" + schematic[:min(ovhSchematicShown, len(schematic))]
	}

	if len(r.name) > ovhImageNameMax || strings.ContainsFunc(r.name, unicode.IsControl) {
		return fmt.Errorf("%q is not a snapshot name (at most %d characters)", r.name, ovhImageNameMax)
	}

	snapshots, err := r.client.snapshots(ctx, r.spec.Region)
	if err != nil {
		return err
	}

	i := slices.IndexFunc(snapshots, func(s ovhAPISnapshot) bool { return s.Name == r.name })

	switch {
	case i >= 0 && strings.TrimSpace(r.spec.Name) == "":
		return fmt.Errorf("a snapshot for this version and schematic exists in %s: %s. Pick it, or give the new one a name", r.spec.Region, snapshots[i].ID)
	case i >= 0:
		return fmt.Errorf("snapshot %s is already named %q: pick another name", snapshots[i].ID, r.name)
	}

	return nil
}

// OVHImageEstimate is the cost line of an image run in region: the flavor the helper would take
// and its hourly price before tax (it runs a few minutes; the snapshot is then billed by its
// storage). Prices are empty when the public catalog does not answer. Creates nothing. The demo
// context answers with samples, without an account. JSON: {"flavor","hourly","currency","region"}.
func OVHImageEstimate(configYAML, contextName, credJSON, region string) (out string, err error) {
	defer maskResult(&out, &err)

	contextName = unmaskContext(configYAML, contextName)

	if region = strings.TrimSpace(region); region == "" {
		return "", errors.New("pick a region")
	}

	if isTalosDemoContext(configYAML, contextName) {
		return toJSON(ovhImageCost{Flavor: "d2-2", Hourly: "0.0099", Currency: "EUR", Region: region})
	}

	c, err := newOVHClient(credJSON)
	if err != nil {
		return "", err
	}

	ctx, cancel := context.WithTimeout(context.Background(), ovhOptionsTimeout)
	defer cancel()

	if _, err := c.pickProject(ctx); err != nil {
		return "", err
	}

	_, cost, err := c.imageFlavor(ctx, region, "")
	if err != nil {
		return "", err
	}

	return toJSON(cost)
}
