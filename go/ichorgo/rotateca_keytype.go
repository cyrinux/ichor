package ichorgo

import (
	stdx509 "crypto/x509"
	"encoding/pem"
	"errors"
	"fmt"
	"time"

	"github.com/siderolabs/crypto/x509"
	machineryconfig "github.com/siderolabs/talos/pkg/machinery/config"
	"github.com/siderolabs/talos/pkg/machinery/config/generate/secrets"
)

// newRotationCA makes the replacement Talos API CA with the key type of the current one
// (currentPEM): an Ed25519 CA stays Ed25519, an ECDSA or RSA CA keeps its curve or key size.
// talosctl 1.15 replaces an Ed25519 CA with ECDSA P-384 instead; the phone keeps the type so
// that a rotation changes the keys and nothing else, on nodes of any Talos version.
func newRotationCA(now time.Time, currentPEM []byte) (*x509.CertificateAuthority, error) {
	block, _ := pem.Decode(currentPEM)
	if block == nil {
		return nil, errors.New("the current CA is not a PEM certificate")
	}

	current, err := stdx509.ParseCertificate(block.Bytes)
	if err != nil {
		return nil, fmt.Errorf("read the current CA: %w", err)
	}

	keyType, err := secrets.KeyTypeOptions(current)
	if err != nil {
		return nil, fmt.Errorf("the current CA's key type: %w", err)
	}

	// The 1.14 contract only sets the default (Ed25519); keyType overrides it.
	return secrets.NewTalosCA(now, machineryconfig.TalosVersion1_14, keyType...)
}
