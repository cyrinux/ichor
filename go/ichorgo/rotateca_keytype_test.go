package ichorgo

import (
	"crypto/ecdsa"
	"crypto/ed25519"
	"crypto/elliptic"
	stdx509 "crypto/x509"
	"encoding/pem"
	"testing"
	"time"

	"github.com/siderolabs/crypto/x509"
)

func TestNewRotationCAKeepsKeyType(t *testing.T) {
	now := time.Now()

	tests := []struct {
		name  string
		opts  []x509.Option
		check func(t *testing.T, pub any)
	}{
		{"ed25519", []x509.Option{x509.SignatureAlgorithm(stdx509.PureEd25519)}, func(t *testing.T, pub any) {
			if _, ok := pub.(ed25519.PublicKey); !ok {
				t.Fatalf("key = %T, want ed25519", pub)
			}
		}},
		{"ecdsa p-256", []x509.Option{x509.ECDSA(true)}, func(t *testing.T, pub any) {
			k, ok := pub.(*ecdsa.PublicKey)
			if !ok || k.Curve != elliptic.P256() {
				t.Fatalf("key = %T, want ecdsa P-256", pub)
			}
		}},
		{"ecdsa p-384", []x509.Option{x509.ECDSACurve(elliptic.P384())}, func(t *testing.T, pub any) {
			k, ok := pub.(*ecdsa.PublicKey)
			if !ok || k.Curve != elliptic.P384() {
				t.Fatalf("key = %T, want ecdsa P-384", pub)
			}
		}},
	}

	for _, tt := range tests {
		t.Run(tt.name, func(t *testing.T) {
			old, err := x509.NewSelfSignedCertificateAuthority(append([]x509.Option{x509.Organization("talos")}, tt.opts...)...)
			if err != nil {
				t.Fatal(err)
			}

			ca, err := newRotationCA(now, old.CrtPEM)
			if err != nil {
				t.Fatal(err)
			}

			block, _ := pem.Decode(ca.CrtPEM)
			crt, err := stdx509.ParseCertificate(block.Bytes)
			if err != nil {
				t.Fatal(err)
			}

			tt.check(t, crt.PublicKey)
		})
	}
}

func TestNewRotationCARejectsGarbage(t *testing.T) {
	if _, err := newRotationCA(time.Now(), []byte("not pem")); err == nil {
		t.Fatal("want an error for a non-PEM CA")
	}
}
