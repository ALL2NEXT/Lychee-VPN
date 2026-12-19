package main

import (
	"crypto/ecdsa"
	"crypto/rand"
	"crypto/x509"
	"encoding/pem"
	"errors"
	"strings"
	"time"

	"github.com/sagernet/sing-box/option"
)

// WARP authenticates the registered public key through a short-lived client
// certificate. Generate it only in memory at check/start time.
func configureWarpCertificate(tls *option.OutboundTLSOptions) error {
	if tls == nil || len(tls.CertificatePublicKeySHA256) != 1 || len(tls.CertificatePublicKeySHA256[0]) != 32 {
		return errors.New("missing WARP peer pin")
	}
	block, _ := pem.Decode([]byte(strings.Join(tls.ClientKey, "\n")))
	if block == nil {
		return errors.New("invalid WARP client key")
	}
	parsed, err := x509.ParsePKCS8PrivateKey(block.Bytes)
	if err != nil {
		return err
	}
	key, ok := parsed.(*ecdsa.PrivateKey)
	if !ok {
		return errors.New("expected WARP ECDSA key")
	}
	now := time.Now()
	cert := &x509.Certificate{NotBefore: now.Add(-time.Hour), NotAfter: now.Add(24 * time.Hour)}
	der, err := x509.CreateCertificate(rand.Reader, cert, cert, &key.PublicKey, key)
	if err != nil {
		return err
	}
	tls.ClientCertificate = []string{string(pem.EncodeToMemory(&pem.Block{Type: "CERTIFICATE", Bytes: der}))}
	return nil
}
