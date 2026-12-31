package main

import (
	"archive/zip"
	"context"
	"crypto/ecdsa"
	"crypto/elliptic"
	"crypto/rand"
	"crypto/tls"
	"crypto/x509"
	"crypto/x509/pkix"
	"encoding/binary"
	"errors"
	"io"
	"math/big"
	"net"
	"net/http"
	"net/http/cgi"
	"net/http/httptest"
	"net/url"
	"os"
	"os/exec"
	"path/filepath"
	"slices"
	"strconv"
	"strings"
	"sync"
	"sync/atomic"
	"testing"
	"time"

	"github.com/go-git/go-git/v5/plumbing"
	"github.com/go-git/go-git/v5/plumbing/filemode"
	"github.com/go-git/go-git/v5/plumbing/object"
	"github.com/go-git/go-git/v5/storage/memory"
	"golang.org/x/crypto/ssh"
)

// A folder with bare repositories, as a server has it. files are "name", "text", ...
func serverFolder(t *testing.T) string {
	t.Setenv("GIT_CONFIG_GLOBAL", os.DevNull)
	t.Setenv("GIT_CONFIG_NOSYSTEM", "1")
	return t.TempDir()
}

func push(t *testing.T, folder, repo, branch, message string, files ...string) string {
	t.Helper()
	work, bare := t.TempDir(), filepath.Join(folder, repo+".git")
	for i := 0; i < len(files); i += 2 {
		name := filepath.Join(work, files[i])
		if err := os.MkdirAll(filepath.Dir(name), 0o755); err != nil {
			t.Fatal(err)
		}
		var err error
		if link, is := strings.CutPrefix(files[i+1], "-> "); is {
			err = os.Symlink(link, name)
		} else {
			err = os.WriteFile(name, []byte(files[i+1]), 0o644)
		}
		if err != nil {
			t.Fatal(err)
		}
	}
	git := func(words ...string) string {
		command := exec.Command("git", append([]string{"-c", "user.name=t", "-c", "user.email=t@example.com"}, words...)...)
		command.Dir = work
		out, err := command.CombinedOutput()
		if err != nil {
			t.Fatalf("git %v: %v\n%s", words, err, out)
		}
		return strings.TrimSpace(string(out))
	}
	if _, err := os.Stat(bare); err != nil {
		git("init", "-q", "--bare", bare)
		git("-C", bare, "config", "http.uploadpack", "true")
	}
	git("init", "-q", "-b", branch)
	git("add", "-A")
	git("commit", "-q", "--allow-empty", "-m", message)
	git("push", "-q", "--force", bare, branch)
	return git("rev-parse", "HEAD")
}

// With the user "me" and the password "secret".
func httpsServer(t *testing.T, folder string) (order, *httptest.Server) {
	program, err := exec.Command("git", "--exec-path").Output()
	if err != nil {
		t.Skip("there is no git here")
	}
	backend := &cgi.Handler{
		Path: filepath.Join(strings.TrimSpace(string(program)), "git-http-backend"),
		Env:  []string{"GIT_PROJECT_ROOT=" + folder, "GIT_HTTP_EXPORT_ALL=1"},
	}
	server := httptest.NewTLSServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		if strings.HasPrefix(r.URL.Path, "/moved/") {
			http.Redirect(w, r, "https://elsewhere.example.com"+r.URL.Path, http.StatusFound)
			return
		}
		if user, password, _ := r.BasicAuth(); user != "me" || password != "secret" {
			w.Header().Set("WWW-Authenticate", "Basic")
			w.WriteHeader(http.StatusUnauthorized)
			return
		}
		backend.ServeHTTP(w, r)
	}))
	t.Cleanup(server.Close)
	address, _ := url.Parse(server.URL)
	port, _ := strconv.Atoi(address.Port())
	return order{Scheme: "https", Host: address.Hostname(), Port: port, User: "me", Password: "secret", Branch: "ldh"}, server
}

func sshServer(t *testing.T, folder, public string) order {
	pair, err := newKey("")
	if err != nil {
		t.Fatal(err)
	}
	host, err := ssh.ParsePrivateKey([]byte(pair.Private))
	if err != nil {
		t.Fatal(err)
	}
	config := &ssh.ServerConfig{PublicKeyCallback: func(_ ssh.ConnMetadata, key ssh.PublicKey) (*ssh.Permissions, error) {
		if strings.HasPrefix(public, strings.TrimSpace(string(ssh.MarshalAuthorizedKey(key)))) {
			return nil, nil
		}
		return nil, errors.New("unknown key")
	}}
	config.AddHostKey(host)
	listener, err := net.Listen("tcp", "127.0.0.1:0")
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { listener.Close() })
	go func() {
		for {
			connection, err := listener.Accept()
			if err != nil {
				return
			}
			go serveSSH(connection, config, folder)
		}
	}()
	return order{Scheme: "ssh", Host: "127.0.0.1", Port: listener.Addr().(*net.TCPAddr).Port, User: "git", Branch: "ldh"}
}

func serveSSH(connection net.Conn, config *ssh.ServerConfig, folder string) {
	_, channels, requests, err := ssh.NewServerConn(connection, config)
	if err != nil {
		return
	}
	go ssh.DiscardRequests(requests)
	for one := range channels {
		channel, requests, err := one.Accept()
		if err != nil {
			return
		}
		go func() {
			defer channel.Close()
			for request := range requests {
				if request.Type != "exec" {
					request.Reply(true, nil)
					continue
				}
				request.Reply(true, nil)
				path := strings.Trim(strings.TrimPrefix(string(request.Payload[4:]), "git-upload-pack "), "'")
				if strings.Contains(path, "forbidden") {
					io.WriteString(channel, "Deploy Key: 1:phone is not authorized to read home/forbidden.\n")
					return
				}
				command := exec.Command("git-upload-pack", filepath.Join(folder, path))
				command.Stdout, command.Stderr = channel, channel.Stderr()
				in, _ := command.StdinPipe()
				go func() { io.Copy(in, channel); in.Close() }()
				status := uint32(0)
				if command.Run() != nil {
					status = 128
				}
				channel.SendRequest("exit-status", false, binary.BigEndian.AppendUint32(nil, status))
				return
			}
		}()
	}
}

func (o order) with(change func(*order)) order { change(&o); return o }

func do(t *testing.T, o order, what string) (answer, error) {
	t.Helper()
	o.Do, o.Work = what, t.TempDir()
	if o.Target == "" {
		o.Target = filepath.Join(o.Work, "result.zip")
	}
	return run(context.Background(), o)
}

func wantFailure(t *testing.T, err error, kind string) *failure {
	t.Helper()
	var f *failure
	if !errors.As(err, &f) || f.kind != kind {
		t.Fatalf("got %v, want %s", err, kind)
	}
	return f
}

func names(t *testing.T, file string) []string {
	t.Helper()
	z, err := zip.OpenReader(file)
	if err != nil {
		t.Fatal(err)
	}
	defer z.Close()
	var all []string
	for _, one := range z.File {
		all = append(all, one.Name)
	}
	return all
}

func TestHTTPS(t *testing.T) {
	folder := serverFolder(t)
	first := push(t, folder, "home/blog", "ldh", "v1.2.0", "index.html", "Hello", "img/a.txt", "a", ".well-known/x", "x")
	push(t, folder, "home/blog", "main", "source", "package.json", "{}")
	server, _ := httpsServer(t, folder)
	server.Path = "home/blog"

	// Nobody knows this certificate, so the first answer is its fingerprint, and nothing was sent yet.
	fingerprint := wantFailure(t, check(context.Background(), server), unknownServer).fingerprint
	_, err := do(t, server, "look")
	if wantFailure(t, err, unknownServer).fingerprint != fingerprint || len(fingerprint) != 95 {
		t.Fatalf("fingerprint %q", fingerprint)
	}
	_, err = do(t, server.with(func(o *order) { o.Fingerprint = "AA:BB" }), "look")
	wantFailure(t, err, changedServer)

	server.Fingerprint = fingerprint
	if err := check(context.Background(), server); err != nil {
		t.Fatal(err)
	}
	if a, err := do(t, server, "look"); err != nil || a.Commit != first {
		t.Fatalf("%+v %v", a, err)
	}
	target := filepath.Join(t.TempDir(), "x.zip")
	a, err := do(t, server.with(func(o *order) { o.Target = target }), "fetch")
	if err != nil || a.Commit != first || a.Version != "v1.2.0" || a.Name != siteZip || a.Signature != "" {
		t.Fatalf("%+v %v", a, err)
	}
	if got := names(t, target); !slices.Equal(got, []string{".well-known/x", "img/a.txt", "index.html"}) {
		t.Fatal(got)
	}

	_, err = do(t, server.with(func(o *order) { o.Password = "wrong" }), "look")
	wantFailure(t, err, wrongLogin)
	_, err = do(t, server.with(func(o *order) { o.Path = "home/nothing" }), "look")
	wantFailure(t, err, noRepository)
	for _, what := range []string{"look", "fetch"} {
		_, err = do(t, server.with(func(o *order) { o.Branch = "gh-pages" }), what)
		wantFailure(t, err, noBranch)
	}
	// The password must not go anywhere else.
	_, err = do(t, server.with(func(o *order) { o.Path = "moved/blog" }), "look")
	if err == nil || !strings.Contains(err.Error(), "elsewhere.example.com") {
		t.Fatal(err)
	}
}

type authority struct {
	certificate *x509.Certificate
	key         *ecdsa.PrivateKey
}

// trusted is an authority that everybody trusts, as far as this process knows. Go only lets us set it once.
var trusted = sync.OnceValues(func() (a authority, err error) {
	if a.key, err = ecdsa.GenerateKey(elliptic.P256(), rand.Reader); err != nil {
		return a, err
	}
	template := &x509.Certificate{
		SerialNumber: big.NewInt(1), Subject: pkix.Name{CommonName: "Test authority"}, NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour),
		IsCA: true, BasicConstraintsValid: true, KeyUsage: x509.KeyUsageCertSign,
	}
	der, err := x509.CreateCertificate(rand.Reader, template, template, a.key.Public(), a.key)
	if err != nil {
		return a, err
	}
	if a.certificate, err = x509.ParseCertificate(der); err != nil {
		return a, err
	}
	roots := x509.NewCertPool()
	roots.AddCert(a.certificate)
	x509.SetFallbackRoots(roots)
	return a, nil
})

// trustedServer has a certificate from the trusted authority. It counts the requests, and those with a login.
func trustedServer(t *testing.T, folder string, names []string, addresses []net.IP) (o order, requests, logins *atomic.Int32) {
	t.Helper()
	t.Setenv("GODEBUG", "x509usefallbackroots=1")
	ca, err := trusted()
	if err != nil {
		t.Fatal(err)
	}
	key, err := ecdsa.GenerateKey(elliptic.P256(), rand.Reader)
	if err != nil {
		t.Fatal(err)
	}
	der, err := x509.CreateCertificate(rand.Reader, &x509.Certificate{
		SerialNumber: big.NewInt(2), NotBefore: time.Now().Add(-time.Hour), NotAfter: time.Now().Add(time.Hour),
		KeyUsage: x509.KeyUsageDigitalSignature, ExtKeyUsage: []x509.ExtKeyUsage{x509.ExtKeyUsageServerAuth}, DNSNames: names, IPAddresses: addresses,
	}, ca.certificate, key.Public(), ca.key)
	if err != nil {
		t.Fatal(err)
	}
	o, plain := httpsServer(t, folder)
	requests, logins = new(atomic.Int32), new(atomic.Int32)
	server := httptest.NewUnstartedServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		requests.Add(1)
		if r.Header.Get("Authorization") != "" {
			logins.Add(1)
		}
		plain.Config.Handler.ServeHTTP(w, r)
	}))
	server.TLS = &tls.Config{Certificates: []tls.Certificate{{Certificate: [][]byte{der}, PrivateKey: key}}}
	server.StartTLS()
	t.Cleanup(server.Close)
	o.Port = server.Listener.Addr().(*net.TCPAddr).Port
	return o, requests, logins
}

// With an address instead of a name, a certificate for any other name must not do.
func TestTrustedCertificateForAnotherName(t *testing.T) {
	folder := serverFolder(t)
	push(t, folder, "blog", "ldh", "v1", "index.html", "Hello")
	server, requests, logins := trustedServer(t, folder, []string{"attacker.example"}, nil)
	server.Path = "blog"

	pinned := server.with(func(o *order) { o.Fingerprint = "AA:BB" })
	for _, one := range []struct {
		server order
		want   string
	}{{server, unknownServer}, {pinned, changedServer}} {
		if f := wantFailure(t, check(context.Background(), one.server), one.want); len(f.fingerprint) != 95 {
			t.Fatalf("fingerprint %q", f.fingerprint)
		}
		for _, what := range []string{"look", "fetch"} {
			_, err := do(t, one.server, what)
			wantFailure(t, err, one.want)
		}
	}
	if requests.Load() != 0 || logins.Load() != 0 {
		t.Fatalf("the server got %d requests, %d of them with the password", requests.Load(), logins.Load())
	}

	// The same authority is fine when the name is the right one, so it's the name that was refused above.
	ca, _ := trusted()
	roots := x509.NewCertPool()
	roots.AddCert(ca.certificate)
	connection, err := tls.Dial("tcp", net.JoinHostPort(server.Host, strconv.Itoa(server.Port)), &tls.Config{RootCAs: roots, ServerName: "attacker.example"})
	if err != nil {
		t.Fatal(err)
	}
	defer connection.Close()
	certificates := connection.ConnectionState().PeerCertificates
	if err := (order{Host: "attacker.example"}).verifyCertificate(certificates, roots); err != nil {
		t.Fatal(err)
	}
	wantFailure(t, order{Host: "git.example.com"}.verifyCertificate(certificates, roots), unknownServer)
	wantFailure(t, order{Host: "attacker.example"}.verifyCertificate(nil, roots), other)
}

func TestTrustedCertificateForThisAddress(t *testing.T) {
	folder := serverFolder(t)
	commit := push(t, folder, "blog", "ldh", "v1", "index.html", "Hello")
	server, requests, logins := trustedServer(t, folder, nil, []net.IP{net.IPv4(127, 0, 0, 1)})
	server.Path = "blog"

	// After somebody has compared a certificate, only that one will do, even if everybody trusts the new one.
	pinned := server.with(func(o *order) { o.Fingerprint = "AA:BB" })
	fingerprint := wantFailure(t, check(context.Background(), pinned), changedServer).fingerprint
	_, err := do(t, pinned, "look")
	wantFailure(t, err, changedServer)
	if requests.Load() != 0 {
		t.Fatalf("the server got %d requests", requests.Load())
	}

	for _, compared := range []string{"", fingerprint} {
		server.Fingerprint = compared
		if err := check(context.Background(), server); err != nil {
			t.Fatal(err)
		}
		if a, err := do(t, server, "look"); err != nil || a.Commit != commit {
			t.Fatalf("%+v %v", a, err)
		}
	}
	if logins.Load() == 0 {
		t.Fatal("the server never got the password")
	}
}

func TestSSH(t *testing.T) {
	folder := serverFolder(t)
	commit := push(t, folder, "home/blog", "ldh", "Better pictures", "index.html", "Hello")
	key, err := newKey("LazyDroidHost on a phone")
	if err != nil {
		t.Fatal(err)
	}
	server := sshServer(t, folder, key.Public)
	server.Path, server.Key = "home/blog", key.Private

	shown := wantFailure(t, check(context.Background(), server), unknownServer).fingerprint
	if !strings.HasPrefix(shown, "SHA256:") {
		t.Fatal(shown)
	}
	server.Fingerprint = shown
	if err := check(context.Background(), server); err != nil {
		t.Fatal(err)
	}
	if a, err := do(t, server, "look"); err != nil || a.Commit != commit {
		t.Fatalf("%+v %v", a, err)
	}
	// "Better pictures" isn't the name of a version.
	if a, err := do(t, server, "fetch"); err != nil || a.Commit != commit || a.Version != "" || a.Name != siteZip {
		t.Fatalf("%+v %v", a, err)
	}
	// A folder without ".git" in its name.
	if err := os.Rename(filepath.Join(folder, "home/blog.git"), filepath.Join(folder, "home/plain")); err != nil {
		t.Fatal(err)
	}
	if a, err := do(t, server.with(func(o *order) { o.Path = "home/plain" }), "look"); err != nil || a.Commit != commit {
		t.Fatalf("%+v %v", a, err)
	}

	// Some servers say it in words.
	_, err = do(t, server.with(func(o *order) { o.Path = "home/forbidden" }), "look")
	wantFailure(t, err, noRepository)

	stranger, _ := newKey("")
	server.Key = stranger.Private
	wantFailure(t, check(context.Background(), server), wrongLogin)
	_, err = do(t, server, "look")
	wantFailure(t, err, wrongLogin)
	server.Fingerprint = "SHA256:other"
	wantFailure(t, check(context.Background(), server), changedServer)
}

func TestContent(t *testing.T) {
	folder := serverFolder(t)
	server, _ := httpsServer(t, folder)
	server.Fingerprint = wantFailure(t, check(context.Background(), server), unknownServer).fingerprint

	push(t, folder, "app", "ldh", "v2", "ldh-app.zip", "zip", "ldh-app.zip.sig", "signature", "index.html", "x")
	target := filepath.Join(t.TempDir(), "x.zip")
	a, err := do(t, server.with(func(o *order) { o.Path, o.Target = "app", target }), "fetch")
	if err != nil || a.Name != programZip || a.Signature != "signature" || a.Version != "v2" {
		t.Fatalf("%+v %v", a, err)
	}
	if text, _ := os.ReadFile(target); string(text) != "zip" {
		t.Fatal(string(text))
	}

	for repo, one := range map[string]struct {
		files []string
		want  string
	}{
		"source": {[]string{"package.json", "{}", "src/index.html", "x"}, "source of the project"},
		"folder": {[]string{"dist/index.html", "x"}, "no index.html at the top"},
		"loose":  {[]string{"ldh.json", "{}"}, "ldh pack"},
		"link":   {[]string{"index.html", "x", "secret", "-> /etc/passwd"}, "secret is a link"},
	} {
		push(t, folder, repo, "ldh", "v1", one.files...)
		_, err := do(t, server.with(func(o *order) { o.Path = repo }), "fetch")
		if f := wantFailure(t, err, badContent); !strings.Contains(f.detail, one.want) {
			t.Errorf("%s: %s", repo, f.detail)
		}
	}
}

func TestSamePackageForSameFiles(t *testing.T) {
	folder := serverFolder(t)
	server, _ := httpsServer(t, folder)
	server.Fingerprint = wantFailure(t, check(context.Background(), server), unknownServer).fingerprint
	server.Path = "blog"
	var packages [2]string
	for i := range packages {
		push(t, folder, "blog", "ldh", "v"+strconv.Itoa(i), "index.html", "Hello", "b", "b", "a/c", "c")
		server.Target = filepath.Join(t.TempDir(), "x.zip")
		if _, err := do(t, server, "fetch"); err != nil {
			t.Fatal(err)
		}
		text, _ := os.ReadFile(server.Target)
		packages[i] = string(text)
	}
	if packages[0] != packages[1] {
		t.Fatal("not the same")
	}
}

// limits are small ones for a test, so it doesn't have to write 500 MB.
func limits(t *testing.T, bytes int64, files int) {
	oldBytes, oldFiles := maxBytes, maxFiles
	t.Cleanup(func() { maxBytes, maxFiles = oldBytes, oldFiles })
	maxBytes, maxFiles = bytes, files
}

// sameFile is a tree with one text under many names. Git keeps the text only once, so little comes from the server.
func sameFile(t *testing.T, text string, times int) *object.Tree {
	t.Helper()
	storage := memory.NewStorage()
	store := func(encode func(plumbing.EncodedObject) error) plumbing.Hash {
		one := storage.NewEncodedObject()
		if err := encode(one); err != nil {
			t.Fatal(err)
		}
		hash, err := storage.SetEncodedObject(one)
		if err != nil {
			t.Fatal(err)
		}
		return hash
	}
	blob := store(func(one plumbing.EncodedObject) error {
		one.SetType(plumbing.BlobObject)
		w, err := one.Writer()
		if err != nil {
			return err
		}
		_, err = io.WriteString(w, text)
		return errors.Join(err, w.Close())
	})
	tree := &object.Tree{}
	for i := range times {
		tree.Entries = append(tree.Entries, object.TreeEntry{Name: "file" + strconv.Itoa(10_000+i), Mode: filemode.Regular, Hash: blob})
	}
	found, err := object.GetTree(storage, store(tree.Encode))
	if err != nil {
		t.Fatal(err)
	}
	return found
}

func wantNothing(t *testing.T, target string) {
	t.Helper()
	if _, err := os.Stat(target); !errors.Is(err, os.ErrNotExist) {
		t.Fatalf("something is left: %v", err)
	}
}

func TestSaveLimits(t *testing.T) {
	limits(t, 1000, 10)
	target := filepath.Join(t.TempDir(), "x.zip")
	file := func(size int) *object.File {
		one, err := sameFile(t, strings.Repeat("x", size), 1).File("file10000")
		if err != nil {
			t.Fatal(err)
		}
		return one
	}
	if err := save(context.Background(), file(1000), target); err != nil {
		t.Fatal(err)
	}
	if info, err := os.Stat(target); err != nil || info.Size() != 1000 {
		t.Fatal(info, err)
	}
	os.Remove(target)

	big := file(1001)
	wantFailure(t, save(context.Background(), big, target), badContent)
	wantNothing(t, target)
	big.Size = 1 // It says that it's small.
	if f := wantFailure(t, save(context.Background(), big, target), badContent); !strings.Contains(f.detail, "500 MB") {
		t.Fatal(f)
	}
	wantNothing(t, target)

	stopped, stop := context.WithCancelCause(context.Background())
	stop(tooLarge())
	wantFailure(t, save(stopped, file(10), target), badContent)
	wantNothing(t, target)
}

func TestZipLimits(t *testing.T) {
	target := filepath.Join(t.TempDir(), "x.zip")
	for name, one := range map[string]struct {
		bytes int64
		files int
		size  int // Of each file.
		times int
		want  string
	}{
		"one text many times": {100_000, 1000, 10_000, 100, "500 MB"},
		"only names":          {10_000, 1000, 0, 200, "500 MB"},
		"too many files":      {100_000, 10, 1, 11, "20,000 files"},
	} {
		t.Run(name, func(t *testing.T) {
			limits(t, one.bytes, one.files)
			tree := sameFile(t, strings.Repeat("x", one.size), one.times)
			if f := wantFailure(t, writeZip(context.Background(), tree, target), badContent); !strings.Contains(f.detail, one.want) {
				t.Fatal(f)
			}
			wantNothing(t, target)
		})
	}

	limits(t, 100_000, 10)
	tree := sameFile(t, "x", 10)
	if err := writeZip(context.Background(), tree, target); err != nil || len(names(t, target)) != 10 {
		t.Fatal(err)
	}
	// Exactly as large as allowed, and then one byte less. The list at the end of the package counts too.
	info, err := os.Stat(target)
	if err != nil {
		t.Fatal(err)
	}
	maxBytes = info.Size()
	if err := writeZip(context.Background(), tree, target); err != nil {
		t.Fatal(err)
	}
	maxBytes--
	wantFailure(t, writeZip(context.Background(), tree, target), badContent)
	wantNothing(t, target)

	maxBytes = 100_000
	stopped, stop := context.WithCancel(context.Background())
	stop()
	if err := writeZip(stopped, tree, target); !errors.Is(err, context.Canceled) {
		t.Fatal(err)
	}
	wantNothing(t, target)
}

func TestKeys(t *testing.T) {
	made, err := newKey("LazyDroidHost on Pixel 7")
	if err != nil || !strings.HasPrefix(made.Public, "ssh-ed25519 ") || !strings.HasSuffix(made.Public, " LazyDroidHost on Pixel 7") {
		t.Fatalf("%s %v", made.Public, err)
	}
	again, err := readKey("\r\n"+strings.ReplaceAll(made.Private, "\n", "\r\n"), "", "LazyDroidHost on Pixel 7")
	if err != nil || again.Public != made.Public {
		t.Fatalf("%s %v", again.Public, err)
	}
	if _, err := exec.LookPath("ssh-keygen"); err != nil {
		t.Skip("there is no ssh-keygen here")
	}
	for _, kind := range []string{"ed25519", "rsa", "ecdsa"} {
		file := filepath.Join(t.TempDir(), "key")
		if out, err := exec.Command("ssh-keygen", "-q", "-t", kind, "-N", "pass words", "-C", "", "-f", file).CombinedOutput(); err != nil {
			t.Fatalf("%v %s", err, out)
		}
		text, _ := os.ReadFile(file)
		public, _ := os.ReadFile(file + ".pub")
		_, err := readKey(string(text), "", "")
		if f := wantFailure(t, err, badKey); f.detail != "passphrase" {
			t.Fatal(f)
		}
		_, err = readKey(string(text), "wrong", "")
		if f := wantFailure(t, err, badKey); f.detail != "wrong-passphrase" {
			t.Fatal(f)
		}
		got, err := readKey(string(text), "pass words", "")
		if err != nil || got.Public != strings.TrimSpace(string(public)) {
			t.Fatalf("%s: %q %v", kind, got.Public, err)
		}
		if _, err := ssh.ParsePrivateKey([]byte(got.Private)); err != nil {
			t.Fatal(kind, err)
		}
	}
	_, err = readKey(made.Public, "", "")
	if f := wantFailure(t, err, badKey); f.detail != "unreadable" {
		t.Fatal(f)
	}
}

func TestUnreachable(t *testing.T) {
	listener, _ := net.Listen("tcp", "127.0.0.1:0")
	port := listener.Addr().(*net.TCPAddr).Port
	listener.Close()
	for _, scheme := range []string{"ssh", "https"} {
		wantFailure(t, check(context.Background(), order{Scheme: scheme, Host: "127.0.0.1", Port: port, User: "git"}), unreachable)
	}
	_, err := do(t, order{Scheme: "https", Host: "nothing.invalid", Path: "a/b", Branch: "ldh"}, "look")
	if f := wantFailure(t, err, unreachable); f.detail != "no-address" {
		t.Fatal(f)
	}
}
