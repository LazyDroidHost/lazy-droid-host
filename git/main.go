// ldh-git gets a branch from any git server for LazyDroidHost. The app starts it once for each task, with an order as JSON on
// its standard input, so no password is ever in a list of processes. The answer is one line of JSON.
package main

import (
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"os"
)

// order is what the app wants. Which fields it needs depends on Do.
type order struct {
	// key makes a new key. import reads one that the user pasted. check connects to the server. look says what the newest commit
	// of a branch is. fetch gets its files.
	Do string `json:"do"`

	// ssh, https or http. The path is that of the repository, without ".git".
	Scheme string `json:"scheme"`
	Host   string `json:"host"`
	Port   int    `json:"port"`
	Path   string `json:"path"`
	Branch string `json:"branch"`

	User string `json:"user"`
	// A password or a token.
	Password string `json:"password"`
	// A private key as text. The passphrase is only for import: the app encrypts what it keeps by itself.
	Key        string `json:"key"`
	Passphrase string `json:"passphrase"`
	// Of the server's key or certificate, after the user has compared it.
	Fingerprint string `json:"fingerprint"`

	// Says whose key it is, where the user adds it.
	Comment string `json:"comment"`
	// An empty folder for what comes from the server, and the file for the result.
	Work   string `json:"work"`
	Target string `json:"target"`
}

type answer struct {
	Error  string `json:"error,omitempty"`
	Detail string `json:"detail,omitempty"`
	// Of a server that nobody has compared yet, or that has another one now.
	Fingerprint string `json:"fingerprint,omitempty"`

	Commit string `json:"commit,omitempty"`
	// What the commit message calls this version. Empty if it doesn't look like a version.
	Version string `json:"version,omitempty"`
	// site.zip or ldh-app.zip.
	Name      string `json:"name,omitempty"`
	Signature string `json:"signature,omitempty"`

	Private string `json:"private,omitempty"`
	Public  string `json:"public,omitempty"`
}

// failure is an error that the app has words for.
type failure struct{ kind, detail, fingerprint string }

func (f *failure) Error() string { return f.kind + ": " + f.detail }

const (
	unknownServer = "unknown-server" // Compare the fingerprint first.
	changedServer = "changed-server" // Not the one that was compared.
	wrongLogin    = "login"
	noRepository  = "no-repository" // Or this login may not see it: servers don't tell.
	noBranch      = "no-branch"
	unreachable   = "unreachable"
	badContent    = "content" // Trying the same commit again is pointless.
	badKey        = "key"
	other         = "other"
)

func main() {
	var o order
	var a answer
	err := json.NewDecoder(io.LimitReader(os.Stdin, 1<<20)).Decode(&o)
	if err == nil {
		a, err = run(context.Background(), o)
	}
	if err != nil {
		a = answer{Error: other, Detail: err.Error()}
		var f *failure
		if errors.As(err, &f) {
			a.Error, a.Detail, a.Fingerprint = f.kind, f.detail, f.fingerprint
		}
	}
	json.NewEncoder(os.Stdout).Encode(a)
}

func run(ctx context.Context, o order) (answer, error) {
	switch o.Do {
	case "key":
		return newKey(o.Comment)
	case "import":
		return readKey(o.Key, o.Passphrase, o.Comment)
	case "check":
		return answer{}, check(ctx, o)
	case "look":
		return look(ctx, o)
	case "fetch":
		return fetch(ctx, o)
	}
	return answer{}, fmt.Errorf("unknown order %q", o.Do)
}
