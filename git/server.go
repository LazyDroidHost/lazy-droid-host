package main

import (
	"context"
	"crypto/sha256"
	"crypto/tls"
	"crypto/x509"
	"errors"
	"fmt"
	"net"
	"net/http"
	"net/url"
	"strconv"
	"strings"
	"time"

	"github.com/go-git/go-git/v5/plumbing/format/pktline"
	"github.com/go-git/go-git/v5/plumbing/transport"
	"github.com/go-git/go-git/v5/plumbing/transport/client"
	githttp "github.com/go-git/go-git/v5/plumbing/transport/http"
	gitssh "github.com/go-git/go-git/v5/plumbing/transport/ssh"
	"golang.org/x/crypto/ssh"
)

const connectTime = 20 * time.Second

// The keys that these publish themselves, so nobody has to compare them:
// https://docs.github.com/en/authentication/keeping-your-account-and-data-secure/githubs-ssh-key-fingerprints
// https://docs.gitlab.com/user/gitlab_com/#ssh-host-keys-fingerprints
var published = map[string]string{
	"github.com": "SHA256:+DiY3wvvV6TuJJhbpZisF/zLDA0zPMSvHdkr4UvCOqU",
	"gitlab.com": "SHA256:eUXGGm1YGsMAS7vkcx6JOJdOGHPem5gQp4taiCfCLB8",
}

// Always in this order, so a server with several keys always shows the same one.
var hostKeyKinds = []string{
	ssh.KeyAlgoED25519, ssh.KeyAlgoECDSA256, ssh.KeyAlgoECDSA384, ssh.KeyAlgoECDSA521, ssh.KeyAlgoRSASHA512, ssh.KeyAlgoRSASHA256,
}

func (o order) port() int {
	if o.Port != 0 {
		return o.Port
	}
	return map[string]int{"ssh": 22, "https": 443, "http": 80}[o.Scheme]
}

func (o order) url(suffix string) string {
	u := url.URL{Scheme: o.Scheme, Host: net.JoinHostPort(o.Host, strconv.Itoa(o.port())), Path: "/" + strings.Trim(o.Path, "/") + suffix}
	if o.Scheme == "ssh" {
		u.User = url.User(o.User)
	}
	return u.String()
}

// judge compares what a server shows with what the user has compared before.
func (o order) judge(shown string) error {
	if o.Fingerprint == "" {
		return &failure{unknownServer, "", shown}
	}
	if o.Fingerprint != shown {
		return &failure{changedServer, "", shown}
	}
	return nil
}

func (o order) checkHostKey(_ string, _ net.Addr, key ssh.PublicKey) error {
	shown := ssh.FingerprintSHA256(key)
	if o.Fingerprint == "" && published[strings.ToLower(o.Host)] == shown {
		return nil
	}
	return o.judge(shown)
}

func (o order) sshConfig() (*ssh.ClientConfig, error) {
	config := &ssh.ClientConfig{User: o.User, HostKeyCallback: o.checkHostKey, HostKeyAlgorithms: hostKeyKinds, Timeout: connectTime}
	if o.Key != "" {
		signer, err := ssh.ParsePrivateKey([]byte(o.Key))
		if err != nil {
			return nil, &failure{badKey, "unreadable", ""}
		}
		config.Auth = []ssh.AuthMethod{ssh.PublicKeys(signer)}
	}
	return config, nil
}

// sshLogin hands our settings to go-git, so it doesn't look for any of its own.
type sshLogin struct{ config *ssh.ClientConfig }

func (sshLogin) Name() string                               { return "ldh" }
func (sshLogin) String() string                             { return "ldh" }
func (l sshLogin) ClientConfig() (*ssh.ClientConfig, error) { return l.config, nil }

func (o order) tlsConfig() *tls.Config {
	return &tls.Config{
		MinVersion: tls.VersionTLS12,
		// Checked in verifyCertificate instead.
		InsecureSkipVerify: true,
		VerifyConnection: func(state tls.ConnectionState) error {
			return o.verifyCertificate(state.PeerCertificates, nil)
		},
	}
}

// verifyCertificate accepts exactly the certificate that the user has compared. Without one, it accepts what everybody trusts for
// this host. No roots means those of the system.
func (o order) verifyCertificate(certs []*x509.Certificate, roots *x509.CertPool) error {
	if len(certs) == 0 {
		return &failure{other, "The server sent no certificate.", ""}
	}
	shown := certificateFingerprint(certs[0])
	if o.Fingerprint != "" {
		return o.judge(shown)
	}
	rest := x509.NewCertPool()
	for _, one := range certs[1:] {
		rest.AddCert(one)
	}
	// The host is from the order, not from the connection: there, it's empty for an IP address, and then any name would do.
	if _, err := certs[0].Verify(x509.VerifyOptions{DNSName: o.Host, Intermediates: rest, Roots: roots}); err == nil {
		return nil
	}
	return o.judge(shown)
}

func certificateFingerprint(certificate *x509.Certificate) string {
	sum := sha256.Sum256(certificate.Raw)
	return strings.ReplaceAll(fmt.Sprintf("% X", sum[:]), " ", ":")
}

func (o order) httpClient() *http.Client {
	return &http.Client{
		Transport: &http.Transport{
			TLSClientConfig: o.tlsConfig(), DialContext: (&net.Dialer{Timeout: connectTime}).DialContext, TLSHandshakeTimeout: connectTime,
			ResponseHeaderTimeout: 2 * time.Minute,
		},
		// The password is only for this server, and must not lose its encryption on the way.
		CheckRedirect: func(next *http.Request, before []*http.Request) error {
			if next.URL.Host != before[0].URL.Host || next.URL.Scheme != before[0].URL.Scheme || len(before) > 5 {
				return &failure{other, "The server sends us on to " + next.URL.Scheme + "://" + next.URL.Host + ". Use that address.", ""}
			}
			return nil
		},
	}
}

// login sets go-git up for this server.
func (o order) login() (transport.AuthMethod, error) {
	switch o.Scheme {
	case "ssh":
		// Otherwise it would read the settings of a user that a phone doesn't have.
		gitssh.DefaultSSHConfig = nil
		config, err := o.sshConfig()
		if err != nil {
			return nil, err
		}
		return sshLogin{config}, nil
	case "https", "http":
		client.InstallProtocol(o.Scheme, githttp.NewClient(o.httpClient()))
		if o.User == "" && o.Password == "" {
			return nil, nil
		}
		user := o.User
		if user == "" {
			user = "git" // With a token, most servers don't care, but want to see something.
		}
		return &githttp.BasicAuth{Username: user, Password: o.Password}, nil
	}
	return nil, fmt.Errorf("unknown scheme %q", o.Scheme)
}

// check finds out what can be known without a repository: whether the server is there, which key or certificate it has, and for
// SSH also whether it knows our key.
func check(ctx context.Context, o order) error {
	ctx, cancel := context.WithTimeout(ctx, 2*connectTime)
	defer cancel()
	if o.Scheme != "ssh" {
		request, err := http.NewRequestWithContext(ctx, "GET", o.url(""), nil)
		if err != nil {
			return err
		}
		response, err := o.httpClient().Transport.RoundTrip(request)
		if err != nil {
			return explain(err)
		}
		return response.Body.Close()
	}
	config, err := o.sshConfig()
	if err != nil {
		return err
	}
	address := net.JoinHostPort(o.Host, strconv.Itoa(o.port()))
	connection, err := (&net.Dialer{Timeout: connectTime}).DialContext(ctx, "tcp", address)
	if err != nil {
		return explain(err)
	}
	defer connection.Close()
	connection.SetDeadline(time.Now().Add(connectTime))
	client, _, _, err := ssh.NewClientConn(connection, address, config)
	if err != nil {
		return explain(err)
	}
	return client.Close()
}

// explain finds the reason in the errors of the libraries.
func explain(err error) error {
	if err == nil {
		return nil
	}
	var ours *failure
	var network net.Error
	var dns *net.DNSError
	var refused *net.OpError
	text := err.Error()
	switch {
	case errors.As(err, &ours):
		return ours
	case errors.Is(err, transport.ErrAuthenticationRequired), errors.Is(err, transport.ErrAuthorizationFailed), strings.Contains(text, "unable to authenticate"):
		return &failure{wrongLogin, text, ""}
	// Over SSH, some servers answer in words that git doesn't expect there, as Gitea does for a deploy key of another repository.
	case errors.Is(err, transport.ErrRepositoryNotFound), errors.Is(err, transport.ErrEmptyRemoteRepository), errors.Is(err, pktline.ErrInvalidPktLen):
		return &failure{noRepository, text, ""}
	case errors.As(err, &dns):
		return &failure{unreachable, "no-address", ""}
	case errors.As(err, &refused), errors.As(err, &network), errors.Is(err, context.DeadlineExceeded):
		return &failure{unreachable, text, ""}
	}
	return err
}
