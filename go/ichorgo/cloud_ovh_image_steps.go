package ichorgo

import (
	"cmp"
	"context"
	"errors"
	"fmt"
	"net/http"
	"net/url"
	"regexp"
	"slices"
	"strings"
	"time"
)

// The steps of StartOVHImage once prepare accepted the request, and its cleanup.

const (
	ovhStatusRescue  = "RESCUE"
	ovhStatusShutoff = "SHUTOFF"

	ovhSnapshotActive = "active"

	ovhCleanupTries = 10

	// ovhRescueTools: what the write needs on the rescue system (blkdiscard is optional).
	ovhRescueTools = "bash wget xz dd lsblk"
	// ovhDisksCommand lists every block device with its parent: a disk is the rescue system's
	// when it, or anything on it, is mounted.
	ovhDisksCommand = "lsblk -P -o NAME,TYPE,MOUNTPOINT,PKNAME"
)

var (
	ovhSnapshotFailed = []string{"error", "killed", "deleted"}
	ovhLsblkField     = regexp.MustCompile(`([A-Z:]+)="([^"]*)"`)
	ovhDiskName       = regexp.MustCompile(`^[a-z][a-z0-9]*$`)
)

// make runs the steps up to the active snapshot; cleanup follows, whatever it returns.
func (r *ovhImageRun) make(ctx context.Context) error {
	if err := r.createHelper(ctx); err != nil {
		return err
	}

	r.emit(hetznerPhaseRescue, "starting instance "+r.instanceID+" in rescue mode")

	address, password, err := r.startRescue(ctx)
	if err != nil {
		return err
	}

	if err := r.write(ctx, address, password); err != nil {
		return err
	}

	if err := r.stopHelper(ctx); err != nil {
		return err
	}

	r.emit(hetznerPhaseSnapshot, "taking the snapshot "+r.name)

	return r.createSnapshot(ctx)
}

func (r *ovhImageRun) instancePath(rest string) string {
	return r.client.path("/instance/" + url.PathEscape(r.instanceID) + rest)
}

// createHelper creates the throwaway instance and waits until it is active. Instances carry no
// label: a POST with no clear answer is not looked for, cleanup names it instead.
func (r *ovhImageRun) createHelper(ctx context.Context) error {
	name := ovhImageHelperName + r.runID

	r.emit(cloudPhaseCreating, "creating the throwaway instance "+name+" ("+r.flavor.Name+" in "+r.spec.Region+")")

	body := map[string]any{
		"name": name, "region": r.spec.Region, "flavorId": r.flavor.ID, "imageId": r.helper, "monthlyBilling": false,
	}

	var instance ovhInstance

	r.instancePosted = true

	if err := r.client.do(ctx, http.MethodPost, r.client.path("/instance"), body, &instance); err != nil {
		var e *ovhError
		if errors.As(err, &e) && e.status < http.StatusInternalServerError {
			r.instancePosted = false
		}

		return err
	}

	if instance.ID == "" {
		return errors.New("OVHcloud answered without an instance id")
	}

	r.instanceID = instance.ID

	_, err := r.waitStatus(ctx, ovhStatusActive, true)

	return err
}

// waitStatus follows the helper until its status is want (and, with address, it has a public
// IPv4). A provider hiccup is polled through; the documented names are all it knows, so a wait
// that ends says the last status it saw.
func (r *ovhImageRun) waitStatus(ctx context.Context, want string, address bool) (ovhInstance, error) {
	deadline := time.Now().Add(r.statusWait)
	last := ""

	for {
		var i ovhInstance

		err := r.client.do(ctx, http.MethodGet, r.instancePath(""), nil, &i)

		switch {
		case err != nil && !ovhTransient(err):
			return i, err
		case err == nil && i.Status == ovhStatusError:
			return i, fmt.Errorf("OVHcloud reports instance %s in error", r.instanceID)
		case err == nil && i.Status == want && (!address || i.address() != ""):
			return i, nil
		case err == nil:
			last = i.Status
		}

		if time.Now().After(deadline) {
			return i, fmt.Errorf("instance %s did not reach %s within %s (last status: %s)", r.instanceID, want, r.statusWait, cmp.Or(last, "none"))
		}

		select {
		case <-ctx.Done():
			return i, ctx.Err()
		case <-time.After(r.poll):
		}
	}
}

// startRescue puts the helper in rescue mode and returns its address and the rescue system's
// root password, which stays in memory: never in a message, the activity log or an error.
func (r *ovhImageRun) startRescue(ctx context.Context) (string, string, error) {
	var resp struct {
		AdminPassword string `json:"adminPassword"`
	}

	if err := r.client.do(ctx, http.MethodPost, r.instancePath("/rescueMode"), map[string]any{"rescue": true}, &resp); err != nil {
		return "", "", err
	}

	if resp.AdminPassword == "" {
		return "", "", errors.New("OVHcloud started rescue mode without a password to sign in with")
	}

	i, err := r.waitStatus(ctx, ovhStatusRescue, true)
	if err != nil {
		return "", "", err
	}

	return i.address(), resp.AdminPassword, nil
}

// write signs in to the rescue system, finds the instance's own disk and writes the image to it.
func (r *ovhImageRun) write(ctx context.Context, address, password string) error {
	conn, err := r.ssh.connectPassword(ctx, address, password)
	if err != nil {
		return err
	}
	defer conn.Close() //nolint:errcheck

	missing, err := conn.output(ctx, "for t in "+ovhRescueTools+`; do command -v "$t" >/dev/null 2>&1 || echo "$t"; done`)
	if err != nil {
		return fmt.Errorf("the rescue system refused a command: %w", err)
	}

	if missing = strings.Join(strings.Fields(missing), ", "); missing != "" {
		return fmt.Errorf("the rescue system has no %s: the image cannot be written there", missing)
	}

	disks, err := conn.output(ctx, ovhDisksCommand)
	if err != nil {
		return fmt.Errorf("the rescue system could not list its disks: %w", err)
	}

	disk, err := ovhInstanceDisk(disks)
	if err != nil {
		return err
	}

	imageURL := cloudImageURL(r.target, cloudPlatformOpenStack)
	r.emit(hetznerPhaseWriting, "writing "+imageURL+" to "+disk)

	return conn.writeImage(ctx, imageURL, disk, func(line string) { r.emit(hetznerPhaseWriting, line) })
}

// ovhInstanceDisk reads ovhDisksCommand's output: the instance's own disk is the one whole disk
// with nothing mounted on it or on its partitions. Anything else (none, two, a name that is not
// a plain device name) is refused: writing the rescue system's disk, or a guessed one, is worse
// than no image.
func ovhInstanceDisk(lsblk string) (string, error) {
	type device struct{ name, kind, mount, parent string }

	var devices []device

	for line := range strings.SplitSeq(lsblk, "\n") {
		var d device

		for _, m := range ovhLsblkField.FindAllStringSubmatch(line, -1) {
			switch m[1] {
			case "NAME":
				d.name = m[2]
			case "TYPE":
				d.kind = m[2]
			case "MOUNTPOINT":
				d.mount = m[2]
			case "PKNAME":
				d.parent = m[2]
			}
		}

		if d.name != "" {
			devices = append(devices, d)
		}
	}

	parent := map[string]string{}
	for _, d := range devices {
		parent[d.name] = d.parent
	}

	inUse := map[string]bool{}

	for _, d := range devices {
		// Walking up the parents marks the disk under a mounted partition, LVM or RAID.
		for name, hops := d.name, 0; d.mount != "" && name != "" && hops < len(devices); name, hops = parent[name], hops+1 {
			inUse[name] = true
		}
	}

	var free, seen []string

	for _, d := range devices {
		if d.kind != "disk" {
			continue
		}

		seen = append(seen, d.name)

		if !inUse[d.name] {
			free = append(free, d.name)
		}
	}

	if len(free) != 1 || !ovhDiskName.MatchString(free[0]) {
		return "", fmt.Errorf("cannot tell which disk to write: the rescue system sees the disks %s, with %d unused", cmp.Or(strings.Join(seen, ", "), "none"), len(free))
	}

	return "/dev/" + free[0], nil
}

// stopHelper leaves rescue mode and stops the helper. Leaving rescue boots the written disk:
// Talos starts with no machine config and waits in maintenance mode on the public address. It
// holds no cluster secret, but the stop follows at once so that it is up for seconds only.
func (r *ovhImageRun) stopHelper(ctx context.Context) error {
	r.emit(hetznerPhaseSnapshot, "leaving rescue mode and stopping instance "+r.instanceID)

	if err := r.client.do(ctx, http.MethodPost, r.instancePath("/rescueMode"), map[string]any{"rescue": false}, nil); err != nil {
		return err
	}

	if _, err := r.waitStatus(ctx, ovhStatusActive, false); err != nil {
		return err
	}

	if err := r.retry(ctx, http.MethodPost, r.instancePath("/stop")); err != nil {
		return err
	}

	_, err := r.waitStatus(ctx, ovhStatusShutoff, false)

	return err
}

// createSnapshot snapshots the stopped helper and waits until the snapshot is active. The
// snapshot's id is the one found under the run's name: prepare checked that none had it.
func (r *ovhImageRun) createSnapshot(ctx context.Context) error {
	r.snapshotPosted = true

	if err := r.client.do(ctx, http.MethodPost, r.instancePath("/snapshot"), map[string]any{"snapshotName": r.name}, nil); err != nil {
		return err
	}

	deadline := time.Now().Add(r.snapshotWait)
	last := ""

	for {
		s, found, err := r.findSnapshot(ctx)

		switch {
		case err != nil && !ovhTransient(err):
			return err
		case found && s.Status == ovhSnapshotActive:
			r.result = ovhImageResult{ImageID: s.ID, Name: r.name, Region: r.spec.Region, SizeGB: s.Size, Created: s.CreationDate}

			return nil
		case found && slices.Contains(ovhSnapshotFailed, s.Status):
			return fmt.Errorf("OVHcloud could not make snapshot %s (%s)", s.ID, s.Status)
		case found:
			last = s.Status
		}

		if time.Now().After(deadline) {
			return fmt.Errorf("the snapshot did not turn active within %s (last status: %s)", r.snapshotWait, cmp.Or(last, "not listed yet"))
		}

		select {
		case <-ctx.Done():
			return ctx.Err()
		case <-time.After(r.poll):
		}
	}
}

// findSnapshot looks for the run's snapshot by its name and keeps its id for the cleanup.
func (r *ovhImageRun) findSnapshot(ctx context.Context) (ovhAPISnapshot, bool, error) {
	snapshots, err := r.client.snapshots(ctx, r.spec.Region)
	if err != nil {
		return ovhAPISnapshot{}, false, err
	}

	for _, s := range snapshots {
		if s.Name == r.name && s.ID != "" {
			r.imageID = s.ID

			return s, true, nil
		}
	}

	return ovhAPISnapshot{}, false, nil
}

// retry sends one call until it holds: an instance refuses a change while a task on it ends (409).
func (r *ovhImageRun) retry(ctx context.Context, method, path string) error {
	var err error

	for try := range ovhCleanupTries {
		err = r.client.do(ctx, method, path, nil, nil)

		var e *ovhError
		if method == http.MethodDelete && errors.As(err, &e) && e.status == http.StatusNotFound {
			return nil
		}

		busy := errors.As(err, &e) && e.status == http.StatusConflict
		if err == nil || !(busy || ovhTransient(err)) {
			return err
		}

		if try < ovhCleanupTries-1 {
			select {
			case <-ctx.Done():
				return err
			case <-time.After(r.poll):
			}
		}
	}

	return err
}

// cleanup deletes what this run created and adds the outcome to why: an unfinished snapshot and
// the helper. Its context is its own: the run's has often ended. A snapshot that is active stays,
// also when the helper could not be deleted. Nothing else is touched: the helper by the id its
// create returned, the snapshot by the id found under the run's name.
func (r *ovhImageRun) cleanup(why error) error {
	ctx, cancel := context.WithTimeout(context.Background(), ovhImageCleanupTimeout)
	defer cancel()

	if why != nil && r.imageID == "" && r.snapshotPosted {
		_, _, _ = r.findSnapshot(ctx) //nolint:errcheck // nothing found is nothing to delete
	}

	var deleted, left []string

	remove := func(what, path string) {
		if err := r.retry(ctx, http.MethodDelete, path); err != nil {
			left = append(left, what+" ("+friendlyError(err)+")")
		} else {
			deleted = append(deleted, what)
		}
	}

	if r.instanceID != "" || (why != nil && r.imageID != "") {
		r.emit(cloudPhaseCleanup, "deleting the throwaway instance")
	}

	if why != nil && r.imageID != "" {
		remove("unfinished snapshot "+r.imageID+" ("+r.name+")", r.client.path("/snapshot/"+url.PathEscape(r.imageID)))
	}

	if r.instanceID != "" {
		remove("instance "+r.instanceID+" ("+ovhImageHelperName+r.runID+")", r.instancePath(""))
	}

	var notes []string
	if len(left) > 0 {
		notes = append(notes, "Could not be deleted, and still billed: "+strings.Join(left, ", ")+". Delete it in the OVHcloud console")
	}

	if r.instancePosted && r.instanceID == "" {
		notes = append(notes, "An instance named "+ovhImageHelperName+r.runID+" may exist without an answer: check the project at OVHcloud")
	}

	stillThere := strings.Join(notes, ". ")

	return cloudCleanupOutcome(why, "snapshot "+r.name+" is ready in "+r.spec.Region, stillThere, deleted)
}
