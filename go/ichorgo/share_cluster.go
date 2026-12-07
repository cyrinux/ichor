package ichorgo

import (
	"bytes"
	"compress/gzip"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"strconv"

	clientconfig "github.com/siderolabs/talos/pkg/machinery/client/config"
)

// Sharing a cluster: the app shows one context of the stored config as QR codes another
// phone scans with its import scanner (QRCodeText, QRPart, QRPartsJoin), and a backup can
// hold only the clusters the user picked.

// qrShareChunk is the base64url characters per code when a config takes several: with
// the "ichor:i/n:" header it fits a version 25 symbol at ECC level L, which phone cameras
// read from another phone's screen (the same size as scripts/qr-parts.py).
const qrShareChunk = 1200

// ExportTalosContext returns the named context alone as a talosconfig, its current context:
// a credential, shown or written only where the user asks.
func ExportTalosContext(storedYAML, contextName string) (out string, err error) {
	// The result is a credential: only the error is masked.
	defer maskErr(&err)

	contextName = unmaskContext(storedYAML, contextName)

	stored, err := parseTalosconfig(storedYAML)
	if err != nil {
		return "", fmt.Errorf("stored talosconfig: %w", err)
	}

	ctx, ok := stored.Contexts[contextName]
	if !ok {
		return "", fmt.Errorf("context %q not found in the stored talosconfig", contextName)
	}

	return encodeConfig(&clientconfig.Config{Context: contextName, Contexts: map[string]*clientconfig.Context{contextName: ctx}})
}

// KeepTalosContexts returns storedYAML with only the contexts namesJSON (a JSON list) names,
// "" when it names none of them: the talosconfig of a backup of some clusters.
func KeepTalosContexts(storedYAML, namesJSON string) (out string, err error) {
	// The result is a talosconfig the app seals in a backup: only the error is masked.
	defer maskErr(&err)

	if storedYAML == "" {
		return "", nil
	}

	keep, err := contextNameSet(storedYAML, namesJSON)
	if err != nil {
		return "", err
	}

	stored, err := parseTalosconfig(storedYAML)
	if err != nil {
		return "", fmt.Errorf("stored talosconfig: %w", err)
	}

	contexts := make(map[string]*clientconfig.Context, len(keep))

	for name, c := range stored.Contexts {
		if keep[name] {
			contexts[name] = c
		}
	}

	if len(contexts) == 0 {
		return "", nil
	}

	kept := *stored
	kept.Contexts = contexts
	kept.Context = defaultContextName(&kept)

	return encodeConfig(&kept)
}

// KeepKubeContexts is KeepTalosContexts for the stored kubeconfig: its clusters and users
// go with the last context using them.
func KeepKubeContexts(storedYAML, namesJSON string) (out string, err error) {
	// The result is a kubeconfig the app seals in a backup: only the error is masked.
	defer maskErr(&err)

	if storedYAML == "" {
		return "", nil
	}

	keep, err := contextNameSet(storedYAML, namesJSON)
	if err != nil {
		return "", err
	}

	stored, err := loadStoredKubeconfig(storedYAML)
	if err != nil {
		return "", err
	}

	kept := *stored
	for _, name := range stored.sortedNames() {
		if !keep[name] {
			kept = kept.without(name)
		}
	}

	if len(kept.Contexts) == 0 {
		return "", nil
	}

	return encodeKubeconfigDoc(&kept)
}

// contextNameSet reads namesJSON, a JSON list of context names as the app shows them
// (screenshot mode may mask them), as the set of real names.
func contextNameSet(configYAML, namesJSON string) (map[string]bool, error) {
	var names []string
	if err := json.Unmarshal([]byte(namesJSON), &names); err != nil {
		return nil, errors.New("context names are not a JSON list")
	}

	set := make(map[string]bool, len(names))
	for _, name := range names {
		set[unmaskContext(configYAML, name)] = true
	}

	return set, nil
}

// QRShareCodes returns the texts of the QR codes that carry configYAML to another phone, as a
// JSON list: one "ichor-config:" code when the compressed config fits one, else the
// "ichor:i/n:" parts the import scanner collects in any order.
func QRShareCodes(configYAML string) (out string, err error) {
	// The codes hold a credential: only the error is masked.
	defer maskErr(&err)

	if !isImportableConfig(configYAML) {
		return "", errors.New("not a talosconfig or a kubeconfig")
	}

	var buf bytes.Buffer

	// No name nor timestamp in the header: the same config always gives the same codes.
	zw, err := gzip.NewWriterLevel(&buf, gzip.BestCompression)
	if err != nil {
		return "", fmt.Errorf("compress config: %w", err)
	}

	if _, err := zw.Write([]byte(configYAML)); err != nil {
		return "", fmt.Errorf("compress config: %w", err)
	}

	if err := zw.Close(); err != nil {
		return "", fmt.Errorf("compress config: %w", err)
	}

	encoded := base64.RawURLEncoding.EncodeToString(buf.Bytes())

	codes := qrShareParts(encoded)
	if codes == nil {
		return "", fmt.Errorf("the config needs more than %d QR codes", qrPartsMax)
	}

	b, err := json.Marshal(codes)
	if err != nil {
		return "", fmt.Errorf("encode codes: %w", err)
	}

	return string(b), nil
}

// qrShareParts splits encoded (base64url of the gzip) into the code texts, nil when it takes
// more than qrPartsMax codes.
func qrShareParts(encoded string) []string {
	if len(importTextPrefix)+len(encoded) <= qrShareChunk {
		return []string{importTextPrefix + encoded}
	}

	total := (len(encoded) + qrShareChunk - 1) / qrShareChunk
	if total > qrPartsMax {
		return nil
	}

	codes := make([]string, 0, total)

	for i := range total {
		chunk := encoded[i*qrShareChunk : min((i+1)*qrShareChunk, len(encoded))]
		codes = append(codes, "ichor:"+strconv.Itoa(i+1)+"/"+strconv.Itoa(total)+":"+chunk)
	}

	return codes
}
