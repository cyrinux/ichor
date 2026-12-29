package ichorgo

import (
	"cmp"
	"context"
	"crypto/ed25519"
	"crypto/rand"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net"
	"net/http"
	"net/http/httptest"
	"slices"
	"strings"
	"sync"
	"testing"
	"time"

	"github.com/siderolabs/talos/pkg/machinery/config/machine"
	"golang.org/x/crypto/ssh"
)

const (
	ovhImgProject  = "/1.0/cloud/project/scratch"
	ovhImgInstance = "helper-1"
	ovhImgSnapshot = "snap-1"
	ovhImgAddress  = "192.0.2.40"
	ovhImgPassword = "sample-rescue-password"
	ovhImgRegion   = "GRA11"

	// The rescue system's own disk is sda (its root is on sda1); the instance's is sdb.
	ovhImgDisks = `NAME="sda" TYPE="disk" MOUNTPOINT="" PKNAME=""
NAME="sda1" TYPE="part" MOUNTPOINT="/" PKNAME="sda"
NAME="sdb" TYPE="disk" MOUNTPOINT="" PKNAME=""
NAME="sdb1" TYPE="part" MOUNTPOINT="" PKNAME="sdb"
NAME="sr0" TYPE="rom" MOUNTPOINT="" PKNAME=""
`
)

// fakeOVHImage is the API of a project as an image run sees it, and the rescue system's SSH
// server. It records every write and every command.
type fakeOVHImage struct {
	mu sync.Mutex

	noRescueRight  bool
	neverActive    bool
	failDelete     bool
	takenName      string // a snapshot of the region already has it
	disks          string
	missingTools   string
	onWrite        func() // blocks the write: Stop's tests
	posts          map[string]map[string]any
	deleted        []string
	commands       []string
	status         string
	instanceExist  bool
	snapshotStatus string // "" before the snapshot POST
	dials          []string
	sshListener    net.Listener
}

func startFakeOVHImage(t *testing.T, f *fakeOVHImage) {
	t.Helper()

	f.posts = map[string]map[string]any{}
	f.disks = cmp.Or(f.disks, ovhImgDisks)

	srv := httptest.NewServer(http.HandlerFunc(f.handle))
	t.Cleanup(srv.Close)

	client, sites := cloudHTTP, ovhSites
	cloudHTTP = func() *http.Client { return srv.Client() }
	ovhSites = map[string]ovhSite{ovhSiteEU: {api: srv.URL + "/1.0", token: srv.URL + "/token", catalog: "FR"}}

	t.Cleanup(func() { cloudHTTP, ovhSites = client, sites })

	f.startSSH(t)
}

func (f *fakeOVHImage) handle(w http.ResponseWriter, r *http.Request) {
	f.mu.Lock()
	defer f.mu.Unlock()

	switch r.URL.Path {
	case "/token":
		fmt.Fprint(w, `{"access_token":"token-1","expires_in":3600}`)

		return
	case "/1.0/order/catalog/public/cloud":
		fmt.Fprint(w, `{"locale":{"currencyCode":"EUR"},"addons":[
			{"planCode":"d2-2.consumption","pricings":[{"intervalUnit":"hour","price":990000}]},
			{"planCode":"b3-8.consumption","pricings":[{"intervalUnit":"hour","price":5120000}]}]}`)

		return
	case "/1.0/cloud/project":
		fmt.Fprint(w, `["scratch"]`)

		return
	}

	switch r.Method {
	case http.MethodPost:
		f.post(w, r)
	case http.MethodDelete:
		f.delete(w, r)
	default:
		f.get(w, r)
	}
}

func (f *fakeOVHImage) get(w http.ResponseWriter, r *http.Request) {
	switch r.URL.Path {
	case ovhImgProject + "/flavor":
		// b3-8 is listed first and is the smallest by size, d2-2 is the cheapest; tiny has no disk.
		fmt.Fprint(w, `[
			{"id":"f-b3","name":"b3-8","region":"GRA11","vcpus":1,"ram":8,"disk":50,"osType":"linux","available":true,"planCodes":{"hourly":"b3-8.consumption"}},
			{"id":"f-d2","name":"d2-2","region":"GRA11","vcpus":1,"ram":2,"disk":25,"osType":"linux","available":true,"planCodes":{"hourly":"d2-2.consumption"}},
			{"id":"f-tiny","name":"tiny","region":"GRA11","vcpus":1,"ram":1,"disk":5,"osType":"linux","available":true},
			{"id":"f-win","name":"win-b3-8","region":"GRA11","vcpus":2,"ram":8,"disk":50,"osType":"windows","available":true}
		]`)
	case ovhImgProject + "/image":
		fmt.Fprint(w, `[
			{"id":"i-deb11","name":"Debian 11","region":"GRA11","status":"active","visibility":"public","creationDate":"2024-01-01T00:00:00Z"},
			{"id":"i-deb12","name":"Debian 12","region":"GRA11","status":"active","visibility":"public","creationDate":"2026-06-01T00:00:00Z"},
			{"id":"i-mine","name":"Debian mine","region":"GRA11","status":"active","visibility":"private","creationDate":"2026-12-01T00:00:00Z"},
			{"id":"i-ubuntu","name":"Ubuntu 24.04","region":"GRA11","status":"active","visibility":"public","creationDate":"2026-12-01T00:00:00Z"}
		]`)
	case ovhImgProject + "/snapshot":
		f.listSnapshots(w)
	case ovhImgProject + "/instance/" + ovhImgInstance:
		f.instance(w)
	default:
		ovhFail(w, http.StatusNotFound, r.URL.Path)
	}
}

func (f *fakeOVHImage) listSnapshots(w http.ResponseWriter) {
	var items []string

	if f.takenName != "" {
		items = append(items, fmt.Sprintf(`{"id":"snap-old","name":%q,"region":"GRA11","status":"active"}`, f.takenName))
	}

	if f.snapshotStatus != "" {
		name, _ := f.posts[ovhImgProject+"/instance/"+ovhImgInstance+"/snapshot"]["snapshotName"].(string)
		items = append(items, fmt.Sprintf(`{"id":%q,"name":%q,"region":"GRA11","status":%q,"size":1.2,"creationDate":"2026-12-29T09:00:00Z"}`,
			ovhImgSnapshot, name, f.snapshotStatus))

		if f.snapshotStatus == "queued" && !f.neverActive {
			f.snapshotStatus = ovhSnapshotActive
		}
	}

	fmt.Fprintf(w, "[%s]", strings.Join(items, ","))
}

func (f *fakeOVHImage) instance(w http.ResponseWriter) {
	if f.status == "BUILD" {
		f.status = ovhStatusActive
	}

	fmt.Fprintf(w, `{"id":%q,"status":%q,"ipAddresses":[{"ip":"10.0.0.4","version":4,"type":"private"},{"ip":%q,"version":4,"type":"public"}]}`,
		ovhImgInstance, f.status, ovhImgAddress)
}

func (f *fakeOVHImage) post(w http.ResponseWriter, r *http.Request) {
	data, _ := io.ReadAll(r.Body)

	var body map[string]any
	_ = json.Unmarshal(data, &body)

	f.posts[r.URL.Path] = body

	switch strings.TrimPrefix(r.URL.Path, ovhImgProject+"/instance") {
	case "":
		f.instanceExist, f.status = true, "BUILD"
		fmt.Fprintf(w, `{"id":%q,"status":"BUILD"}`, ovhImgInstance)
	case "/" + ovhImgInstance + "/rescueMode":
		f.rescue(w, body)
	case "/" + ovhImgInstance + "/stop":
		f.status = ovhStatusShutoff
	case "/" + ovhImgInstance + "/snapshot":
		f.snapshotStatus = "queued"
	default:
		ovhFail(w, http.StatusNotFound, r.URL.Path)
	}
}

func (f *fakeOVHImage) rescue(w http.ResponseWriter, body map[string]any) {
	if f.noRescueRight {
		ovhFail(w, http.StatusForbidden, "action publicCloudProject:apiovh:instance/rescueMode/create denied")

		return
	}

	if body["rescue"] == true {
		f.status = ovhStatusRescue
		fmt.Fprintf(w, `{"adminPassword":%q}`, ovhImgPassword)

		return
	}

	f.status = ovhStatusActive
	fmt.Fprint(w, `{"adminPassword":null}`)
}

func (f *fakeOVHImage) delete(w http.ResponseWriter, r *http.Request) {
	if f.failDelete {
		ovhFail(w, http.StatusForbidden, "not allowed")

		return
	}

	f.deleted = append(f.deleted, r.URL.Path)

	switch r.URL.Path {
	case ovhImgProject + "/instance/" + ovhImgInstance:
		f.instanceExist = false
	case ovhImgProject + "/snapshot/" + ovhImgSnapshot:
		f.snapshotStatus = ""
	default:
		ovhFail(w, http.StatusNotFound, r.URL.Path)
	}
}

func (f *fakeOVHImage) startSSH(t *testing.T) {
	t.Helper()

	_, private, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		t.Fatal(err)
	}

	hostKey, err := ssh.NewSignerFromKey(private)
	if err != nil {
		t.Fatal(err)
	}

	config := &ssh.ServerConfig{PasswordCallback: func(meta ssh.ConnMetadata, password []byte) (*ssh.Permissions, error) {
		if meta.User() != "root" || string(password) != ovhImgPassword {
			return nil, errors.New("wrong password")
		}

		return &ssh.Permissions{}, nil
	}}
	config.AddHostKey(hostKey)

	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}

	f.sshListener = listener
	t.Cleanup(func() { _ = listener.Close() })

	go func() {
		for {
			conn, err := listener.Accept()
			if err != nil {
				return
			}

			go serveFakeSSH(conn, config, f.runCommand)
		}
	}()
}

// serveFakeSSH answers each exec request with run's output and exit code.
func serveFakeSSH(conn net.Conn, config *ssh.ServerConfig, run func(string, ssh.Channel) uint32) {
	sshConn, channels, requests, err := ssh.NewServerConn(conn, config)
	if err != nil {
		return
	}
	defer sshConn.Close() //nolint:errcheck

	go ssh.DiscardRequests(requests)

	for newChannel := range channels {
		channel, reqs, err := newChannel.Accept()
		if err != nil {
			return
		}

		go func() {
			defer channel.Close() //nolint:errcheck

			for req := range reqs {
				if req.Type != "exec" {
					_ = req.Reply(false, nil)

					continue
				}

				var exec struct{ Command string }
				_ = ssh.Unmarshal(req.Payload, &exec)
				_ = req.Reply(true, nil)

				code := run(exec.Command, channel)
				_, _ = channel.SendRequest("exit-status", false, ssh.Marshal(struct{ Status uint32 }{code}))

				return
			}
		}()
	}
}

func (f *fakeOVHImage) runCommand(command string, channel ssh.Channel) uint32 {
	f.mu.Lock()
	f.commands = append(f.commands, command)
	onWrite, disks, missing := f.onWrite, f.disks, f.missingTools
	f.mu.Unlock()

	switch {
	case strings.Contains(command, "command -v"):
		fmt.Fprint(channel, missing)
	case strings.HasPrefix(command, "lsblk"):
		fmt.Fprint(channel, disks)
	case strings.Contains(command, "wget"):
		if onWrite != nil {
			onWrite()
		}

		fmt.Fprint(channel.Stderr(), "1048576 bytes copied, 1 s\n")
	}

	return 0
}

func (f *fakeOVHImage) imageRun(cfg string, rec *joinRecorder) *ovhImageRun {
	return &ovhImageRun{
		config: cfg, context: "fake", credJSON: ovhTestCred,
		spec:     ovhImageSpec{TemplateNode: joinTemplateNode, Region: ovhImgRegion},
		listener: maskedJoinListener{rec}, poll: joinPollInterval, statusWait: time.Second, snapshotWait: 20 * joinPollInterval,
		ssh: hetznerSSH{
			dial: func(ctx context.Context, network, address string) (net.Conn, error) {
				f.mu.Lock()
				f.dials = append(f.dials, address)
				f.mu.Unlock()

				return (&net.Dialer{}).DialContext(ctx, network, f.sshListener.Addr().String())
			},
			bootWait: time.Second, retry: joinPollInterval,
		},
	}
}

// gone says the project holds no helper and, unless the run succeeded, no snapshot of the run.
func (f *fakeOVHImage) gone(t *testing.T, succeeded bool) {
	t.Helper()

	f.mu.Lock()
	defer f.mu.Unlock()

	if f.instanceExist || (!succeeded && f.snapshotStatus != "") {
		t.Errorf("left behind: instance %v, snapshot %q (deleted %v)", f.instanceExist, f.snapshotStatus, f.deleted)
	}
}

func (f *fakeOVHImage) wrote() bool {
	f.mu.Lock()
	defer f.mu.Unlock()

	return slices.ContainsFunc(f.commands, func(c string) bool { return strings.Contains(c, "dd of=") })
}

func TestOVHImageHappyPath(t *testing.T) {
	withDataDir(t)

	_, cfg, _ := joinCluster(t, machine.TypeWorker)
	f := &fakeOVHImage{}
	startFakeOVHImage(t, f)

	rec := newJoinRecorder()
	f.imageRun(cfg, rec).start(time.Minute)

	result, msg, events := rec.wait(t)
	if msg != "" {
		t.Fatalf("error %q, events %+v", msg, events)
	}

	want := []string{cloudPhaseCreating, hetznerPhaseRescue, hetznerPhaseWriting, hetznerPhaseSnapshot, cloudPhaseCleanup, joinPhaseDone}
	if got := joinPhasesOf(events); !slices.Equal(got, want) {
		t.Errorf("phases = %v, want %v", got, want)
	}

	r := decodeJSON[ovhImageResult](t, result, nil)
	if r.ImageID != ovhImgSnapshot || r.Region != ovhImgRegion || r.SizeGB != 1.2 || r.Created == "" ||
		!strings.HasPrefix(r.Name, "talos-v1.14.2-") || len(r.Name) != len("talos-v1.14.2-")+ovhSchematicShown {
		t.Errorf("result = %+v", r)
	}

	f.gone(t, true)
	f.checkHappyWrites(t, r.Name)

	if slices.Contains(f.deleted, ovhImgProject+"/snapshot/"+ovhImgSnapshot) {
		t.Errorf("the finished snapshot was deleted: %v", f.deleted)
	}

	if !slices.Contains(f.dials, net.JoinHostPort(ovhImgAddress, "22")) {
		t.Errorf("dials = %v", f.dials)
	}

	for _, e := range events {
		if strings.Contains(e.Message, ovhImgPassword) || strings.Contains(e.Message, "sample-ovh-secret") {
			t.Errorf("a progress line carries a secret: %q", e.Message)
		}
	}

	entries := readAudit(t, "fake", ovhImageAuditAction)
	if len(entries) != 1 || entries[0].Outcome != auditOK || !strings.Contains(entries[0].Params, "region=GRA11 flavor=d2-2 version=v1.14.2 image="+ovhImgSnapshot) ||
		strings.Contains(entries[0].Params, ovhImgPassword) {
		t.Errorf("audit = %+v", entries)
	}
}

func (f *fakeOVHImage) checkHappyWrites(t *testing.T, name string) {
	t.Helper()

	instance := f.posts[ovhImgProject+"/instance"]
	if instance["flavorId"] != "f-d2" || instance["imageId"] != "i-deb12" || instance["region"] != ovhImgRegion ||
		instance["monthlyBilling"] != false || !strings.HasPrefix(fmt.Sprint(instance["name"]), ovhImageHelperName) {
		t.Errorf("POST /instance = %+v (d2-2 is the cheapest flavor with a disk, Debian 12 the newest public Debian)", instance)
	}

	if s := f.posts[ovhImgProject+"/instance/"+ovhImgInstance+"/snapshot"]; s["snapshotName"] != name {
		t.Errorf("POST snapshot = %+v", s)
	}

	if _, ok := f.posts[ovhImgProject+"/instance/"+ovhImgInstance+"/stop"]; !ok {
		t.Errorf("no stop: %v", f.posts)
	}

	if len(f.commands) != 4 || !strings.Contains(f.commands[0], "command -v") || !strings.HasPrefix(f.commands[1], "lsblk") ||
		!strings.HasPrefix(f.commands[2], "blkdiscard --force /dev/sdb") {
		t.Fatalf("commands = %q", f.commands)
	}

	write := f.commands[3]
	if !strings.Contains(write, "pipefail") || !strings.Contains(write, "/v1.14.2/openstack-amd64.raw.xz") ||
		!strings.Contains(write, "xz -cd | dd of=/dev/sdb bs=4M") {
		t.Errorf("write command = %q", write)
	}
}

func TestOVHImageFailures(t *testing.T) {
	cases := []struct {
		name        string
		fake        *fakeOVHImage
		wantInError []string
		wantWrite   bool
	}{
		{
			name: "a refused rescue names the policy", fake: &fakeOVHImage{noRescueRight: true},
			wantInError: []string{"rescueMode/create denied", "IAM policy", "Deleted: instance " + ovhImgInstance},
		},
		{
			name: "two unused disks: no guess", fake: &fakeOVHImage{disks: strings.ReplaceAll(ovhImgDisks, `MOUNTPOINT="/"`, `MOUNTPOINT=""`)},
			wantInError: []string{"cannot tell which disk to write", "sda, sdb", "instance " + ovhImgInstance},
		},
		{
			name: "every disk in use: no guess", fake: &fakeOVHImage{disks: strings.ReplaceAll(ovhImgDisks, `NAME="sdb1" TYPE="part" MOUNTPOINT=""`, `NAME="sdb1" TYPE="part" MOUNTPOINT="/mnt"`)},
			wantInError: []string{"cannot tell which disk to write", "0 unused"},
		},
		{
			name: "the rescue system lacks a tool", fake: &fakeOVHImage{missingTools: "xz\n"},
			wantInError: []string{"has no xz", "instance " + ovhImgInstance},
		},
		{
			name: "a snapshot that never turns active", fake: &fakeOVHImage{neverActive: true},
			wantInError: []string{"did not turn active", "last status: queued", "unfinished snapshot " + ovhImgSnapshot, "instance " + ovhImgInstance},
			wantWrite:   true,
		},
	}

	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			withDataDir(t)

			_, cfg, _ := joinCluster(t, machine.TypeWorker)
			startFakeOVHImage(t, c.fake)

			rec := newJoinRecorder()
			c.fake.imageRun(cfg, rec).start(time.Minute)

			result, msg, _ := rec.wait(t)
			if result != "" {
				t.Errorf("result = %q", result)
			}

			for _, want := range c.wantInError {
				if !strings.Contains(msg, want) {
					t.Errorf("error = %q, want %q in it", msg, want)
				}
			}

			if strings.Contains(msg, ovhImgPassword) {
				t.Errorf("the error carries the rescue password: %q", msg)
			}

			if c.fake.wrote() != c.wantWrite {
				t.Errorf("wrote = %v, want %v (commands %q)", c.fake.wrote(), c.wantWrite, c.fake.commands)
			}

			c.fake.gone(t, false)

			if entries := readAudit(t, "fake", ovhImageAuditAction); len(entries) != 1 || entries[0].Outcome == auditOK {
				t.Errorf("audit = %+v", entries)
			}
		})
	}
}

func TestOVHImageStopDuringWriteCleansUp(t *testing.T) {
	withDataDir(t)

	_, cfg, _ := joinCluster(t, machine.TypeWorker)

	writing := make(chan struct{})
	release := make(chan struct{})
	t.Cleanup(func() { close(release) })

	f := &fakeOVHImage{onWrite: func() {
		close(writing)
		<-release
	}}
	startFakeOVHImage(t, f)

	rec := newJoinRecorder()
	run := f.imageRun(cfg, rec).start(time.Minute)

	<-writing
	run.Cancel()

	_, msg, _ := rec.wait(t)
	if !strings.Contains(msg, "stopped") || !strings.Contains(msg, "instance "+ovhImgInstance) {
		t.Errorf("error = %q", msg)
	}

	f.gone(t, false)

	if _, ok := f.posts[ovhImgProject+"/instance/"+ovhImgInstance+"/snapshot"]; ok {
		t.Errorf("a snapshot was taken after the stop: %v", f.posts)
	}
}

func TestOVHImageFailedCleanupNamesTheInstance(t *testing.T) {
	withDataDir(t)

	_, cfg, _ := joinCluster(t, machine.TypeWorker)
	f := &fakeOVHImage{failDelete: true}
	startFakeOVHImage(t, f)

	rec := newJoinRecorder()
	f.imageRun(cfg, rec).start(time.Minute)

	_, msg, _ := rec.wait(t)
	for _, want := range []string{"is ready in GRA11", "instance " + ovhImgInstance + " (" + ovhImageHelperName, "still billed", "OVHcloud console"} {
		if !strings.Contains(msg, want) {
			t.Errorf("error = %q, want %q in it", msg, want)
		}
	}
}

func TestOVHImageRefusedBeforeAnyWrite(t *testing.T) {
	cases := []struct {
		name string
		fake *fakeOVHImage
		edit func(*ovhImageRun)
		want string
	}{
		{name: "the name is taken", fake: &fakeOVHImage{takenName: "talos-v1.14.2-376567988ad3"}, edit: func(r *ovhImageRun) { r.spec.Name = "talos-v1.14.2-376567988ad3" }, want: "already named"},
		{name: "no region", fake: &fakeOVHImage{}, edit: func(r *ovhImageRun) { r.spec.Region = " " }, want: "pick a region"},
		{name: "a flavor without a disk", fake: &fakeOVHImage{}, edit: func(r *ovhImageRun) { r.spec.FlavorID = "f-tiny" }, want: "tiny cannot run the helper"},
		{name: "an unknown flavor", fake: &fakeOVHImage{}, edit: func(r *ovhImageRun) { r.spec.FlavorID = "nope" }, want: "cannot be ordered"},
		{name: "a member that cannot be read", fake: &fakeOVHImage{}, edit: func(r *ovhImageRun) { r.spec.TemplateNode = "192.0.2.99" }, want: "192.0.2.99"},
	}

	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			withDataDir(t)

			_, cfg, _ := joinCluster(t, machine.TypeWorker)
			startFakeOVHImage(t, c.fake)

			rec := newJoinRecorder()
			run := c.fake.imageRun(cfg, rec)
			c.edit(run)
			run.start(time.Minute)

			_, msg, _ := rec.wait(t)
			if !strings.Contains(msg, c.want) {
				t.Errorf("error = %q, want %q in it", msg, c.want)
			}

			if len(c.fake.posts) != 0 {
				t.Errorf("writes = %+v", c.fake.posts)
			}
		})
	}
}

// The default name is the version and the schematic: a second run of the same is refused.
func TestOVHImageNameClash(t *testing.T) {
	withDataDir(t)

	_, cfg, _ := joinCluster(t, machine.TypeWorker)
	probe := &fakeOVHImage{}
	startFakeOVHImage(t, probe)

	rec := newJoinRecorder()
	probe.imageRun(cfg, rec).start(time.Minute)

	result, msg, _ := rec.wait(t)
	if msg != "" {
		t.Fatal(msg)
	}

	name := decodeJSON[ovhImageResult](t, result, nil).Name

	f := &fakeOVHImage{takenName: name}
	startFakeOVHImage(t, f)

	rec = newJoinRecorder()
	f.imageRun(cfg, rec).start(time.Minute)

	if _, msg, _ := rec.wait(t); !strings.Contains(msg, "exists in GRA11: snap-old") || len(f.posts) != 0 {
		t.Errorf("error = %q, writes = %v", msg, f.posts)
	}
}

func TestOVHImageDemo(t *testing.T) {
	withDataDir(t)

	cfg, err := DemoConfig()
	if err != nil {
		t.Fatal(err)
	}

	rec := newJoinRecorder()
	StartOVHImage(cfg, "", ovhTestCred, `{"region":"GRA11"}`, rec)

	if _, msg, _ := rec.wait(t); msg != errDemoUnavailable.Error() {
		t.Errorf("demo image = %q", msg)
	}

	out, err := OVHImageEstimate(cfg, "", "", ovhImgRegion)
	if c := decodeJSON[ovhImageCost](t, out, err); c.Flavor == "" || c.Hourly == "" || c.Region != ovhImgRegion {
		t.Errorf("demo estimate = %+v", c)
	}
}

func TestOVHImageEstimate(t *testing.T) {
	f := &fakeOVHImage{}
	startFakeOVHImage(t, f)

	out, err := OVHImageEstimate("", "", ovhTestCred, ovhImgRegion)
	if c := decodeJSON[ovhImageCost](t, out, err); c != (ovhImageCost{Flavor: "d2-2", Hourly: "0.0099", Currency: "EUR", Region: ovhImgRegion}) {
		t.Errorf("estimate = %+v", c)
	}

	if _, err := OVHImageEstimate("", "", ovhTestCred, " "); err == nil {
		t.Error("no region: no error")
	}

	if len(f.posts) != 0 {
		t.Errorf("an estimate wrote: %v", f.posts)
	}
}

func TestOVHImageEstimateWithoutCatalog(t *testing.T) {
	startFakeOVH(t, &fakeOVH{noCatalog: true})

	out, err := OVHImageEstimate("", "", ovhTestCred, ovhImgRegion)
	// Without prices the smallest flavor with a disk: b3-8 (2 vCPUs) before b3-16.
	if c := decodeJSON[ovhImageCost](t, out, err); c != (ovhImageCost{Flavor: "b3-8", Region: ovhImgRegion}) {
		t.Errorf("estimate = %+v", c)
	}
}

func TestOVHInstanceDisk(t *testing.T) {
	cases := []struct {
		name, lsblk, want, fail string
	}{
		{name: "the disk next to the rescue root", lsblk: ovhImgDisks, want: "/dev/sdb"},
		{
			name: "virtio, root on LVM",
			lsblk: `NAME="vda" TYPE="disk" MOUNTPOINT="" PKNAME=""
NAME="vda1" TYPE="part" MOUNTPOINT="" PKNAME="vda"
NAME="vg-root" TYPE="lvm" MOUNTPOINT="/" PKNAME="vda1"
NAME="vdb" TYPE="disk" MOUNTPOINT="" PKNAME=""`,
			want: "/dev/vdb",
		},
		{name: "nothing listed", lsblk: "", fail: "none"},
		{name: "a name that is not a device", lsblk: `NAME="sd b" TYPE="disk" MOUNTPOINT="" PKNAME=""`, fail: "cannot tell"},
	}

	for _, c := range cases {
		t.Run(c.name, func(t *testing.T) {
			got, err := ovhInstanceDisk(c.lsblk)

			switch {
			case c.fail != "" && (err == nil || !strings.Contains(err.Error(), c.fail)):
				t.Errorf("err = %v, want %q in it", err, c.fail)
			case c.fail == "" && (err != nil || got != c.want):
				t.Errorf("disk = %q, %v, want %q", got, err, c.want)
			}
		})
	}
}
