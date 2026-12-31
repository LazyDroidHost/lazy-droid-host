package main

import (
	"archive/zip"
	"context"
	"errors"
	"fmt"
	"io"
	"io/fs"
	"os"
	"path/filepath"
	"regexp"
	"strings"
	"time"

	"github.com/go-git/go-git/v5"
	"github.com/go-git/go-git/v5/config"
	"github.com/go-git/go-git/v5/plumbing"
	"github.com/go-git/go-git/v5/plumbing/filemode"
	"github.com/go-git/go-git/v5/plumbing/object"
	"github.com/go-git/go-git/v5/storage/memory"
)

const (
	programZip = "ldh-app.zip"
	siteZip    = "site.zip"
)

// As for a release. For what comes from the server, and again for the package: a small branch can have the same file many times.
// Only tests change these.
var (
	maxBytes int64 = 500 << 20
	maxFiles       = 20_000
)

// A commit message such as "v1.2.0", "1.2.0-beta.1", "2026-12-30" or "build-57" is the name of the version.
var versionName = regexp.MustCompile(`^[A-Za-z0-9][A-Za-z0-9._+-]{0,49}$`)

// withRepository tries the usual address first. A folder on a plain server may have a name without ".git".
func withRepository(o order, do func(url string) error) error {
	err := do(o.url(".git"))
	var f *failure
	if errors.As(err, &f) && f.kind == noRepository {
		if again := do(o.url("")); again == nil {
			return nil
		}
	}
	return err
}

func look(ctx context.Context, o order) (a answer, err error) {
	login, err := o.login()
	if err != nil {
		return a, err
	}
	err = withRepository(o, func(url string) error {
		remote := git.NewRemote(memory.NewStorage(), &config.RemoteConfig{Name: "origin", URLs: []string{url}})
		found, err := remote.ListContext(ctx, &git.ListOptions{Auth: login})
		if err != nil {
			return explain(err)
		}
		for _, one := range found {
			if one.Name() == plumbing.NewBranchReferenceName(o.Branch) {
				a.Commit = one.Hash().String()
				return nil
			}
		}
		return &failure{noBranch, "", ""}
	})
	return a, err
}

func fetch(ctx context.Context, o order) (a answer, err error) {
	login, err := o.login()
	if err != nil {
		return a, err
	}
	ctx, cancel := context.WithCancelCause(ctx)
	defer cancel(nil)
	go watchSize(ctx, o.Work, cancel)

	name := plumbing.NewBranchReferenceName(o.Branch)
	folder, try := "", 0
	err = withRepository(o, func(url string) error {
		try++
		folder = filepath.Join(o.Work, fmt.Sprint("git", try))
		repository, err := git.PlainInit(folder, true)
		if err != nil {
			return err
		}
		remote, err := repository.CreateRemote(&config.RemoteConfig{Name: "origin", URLs: []string{url}})
		if err != nil {
			return err
		}
		spec := config.RefSpec(fmt.Sprintf("+%s:%s", name, name))
		err = remote.FetchContext(ctx, &git.FetchOptions{RefSpecs: []config.RefSpec{spec}, Depth: 1, Auth: login, Tags: git.NoTags})
		if cause := context.Cause(ctx); cause != nil {
			return cause
		}
		if errors.As(err, &git.NoMatchingRefSpecError{}) {
			return &failure{noBranch, "", ""}
		}
		return explain(err)
	})
	if err != nil {
		return a, err
	}

	repository, err := git.PlainOpen(folder)
	if err != nil {
		return a, err
	}
	ref, err := repository.Reference(name, true)
	if err != nil {
		return a, err
	}
	commit, err := repository.CommitObject(ref.Hash())
	if err != nil {
		return a, err
	}
	tree, err := commit.Tree()
	if err != nil {
		return a, err
	}
	a.Commit = commit.Hash.String()
	if first := strings.TrimSpace(strings.SplitN(commit.Message, "\n", 2)[0]); versionName.MatchString(first) && strings.ContainsAny(first, "0123456789") {
		a.Version = first
	}
	a.Name, a.Signature, err = pack(ctx, tree, o.Target)
	return a, err
}

// watchSize stops a server that sends too much. How much it is, git only says once it's all here.
func watchSize(ctx context.Context, folder string, cancel context.CancelCauseFunc) {
	for {
		select {
		case <-ctx.Done():
			return
		case <-time.After(time.Second):
		}
		var bytes int64
		filepath.WalkDir(folder, func(_ string, entry fs.DirEntry, err error) error {
			if err == nil && entry.Type().IsRegular() {
				if info, err := entry.Info(); err == nil {
					bytes += info.Size()
				}
			}
			return nil
		})
		if bytes > maxBytes {
			cancel(tooLarge())
		}
	}
}

// pack makes one file out of the branch, in the form of a release. The app then handles it like any other one.
func pack(ctx context.Context, tree *object.Tree, target string) (name, signature string, err error) {
	for _, whole := range []string{programZip, siteZip} {
		file, err := tree.File(whole)
		if err != nil {
			continue
		}
		if whole == programZip {
			if sig, err := tree.File(programZip + ".sig"); err == nil && sig.Size < 8<<10 {
				if signature, err = sig.Contents(); err != nil {
					return "", "", err
				}
			}
		}
		return whole, signature, save(ctx, file, target)
	}
	if _, err := tree.File("index.html"); err != nil {
		return "", "", &failure{badContent, "There is no index.html at the top of the branch, and no ldh-app.zip." + hint(tree), ""}
	}
	return siteZip, "", writeZip(ctx, tree, target)
}

// hint helps with the most likely mistake: the branch with the source instead of the finished files.
func hint(tree *object.Tree) string {
	for _, one := range tree.Entries {
		switch one.Name {
		case "package.json", "go.mod", "Cargo.toml", "Dockerfile", "src", "hugo.toml", "_config.yml", "requirements.txt":
			return " It looks like the source of the project. The phone can't build it: choose a branch with the finished files."
		case "ldh.json":
			return " There is an ldh.json: pack the folder with ldh pack, and put the ldh-app.zip into the branch."
		}
	}
	return ""
}

func tooLarge() error { return &failure{badContent, "The branch is larger than 500 MB.", ""} }

// limitWriter never lets more than maxBytes through, whatever the server says about the sizes.
type limitWriter struct {
	ctx     context.Context
	out     io.Writer
	written int64
}

func (l *limitWriter) Write(p []byte) (int, error) {
	if l.ctx.Err() != nil {
		return 0, context.Cause(l.ctx)
	}
	if int64(len(p)) > maxBytes-l.written {
		return 0, tooLarge()
	}
	n, err := l.out.Write(p)
	l.written += int64(n)
	return n, err
}

// create makes the target with what fill writes. After an error, nothing of it stays.
func create(ctx context.Context, target string, fill func(out io.Writer) error) error {
	out, err := os.Create(target)
	if err != nil {
		return err
	}
	if err = errors.Join(fill(&limitWriter{ctx: ctx, out: out}), out.Close()); err != nil {
		os.Remove(target)
	}
	return err
}

func save(ctx context.Context, file *object.File, target string) error {
	if file.Size > maxBytes {
		return tooLarge()
	}
	in, err := file.Reader()
	if err != nil {
		return err
	}
	defer in.Close()
	return create(ctx, target, func(out io.Writer) error {
		_, err := io.Copy(out, in)
		return err
	})
}

func writeZip(ctx context.Context, tree *object.Tree, target string) error {
	return create(ctx, target, func(out io.Writer) error { return zipTree(tree, out) })
}

func zipTree(tree *object.Tree, out io.Writer) error {
	z := zip.NewWriter(out)
	walker := object.NewTreeWalker(tree, true, nil)
	defer walker.Close()
	files := 0
	for {
		name, entry, err := walker.Next()
		if err == io.EOF {
			break
		} else if err != nil {
			return err
		}
		switch entry.Mode {
		case filemode.Dir:
			continue
		case filemode.Symlink:
			return &failure{badContent, name + " is a link. Only files and folders are allowed.", ""}
		case filemode.Submodule:
			return &failure{badContent, name + " is another repository (a submodule). Only files and folders are allowed.", ""}
		}
		if files++; files > maxFiles {
			return &failure{badContent, "The branch has more than 20,000 files.", ""}
		}
		blob, err := tree.TreeEntryFile(&entry)
		if err != nil {
			return err
		}
		// Not compressed, because it's unpacked right away. The same time everywhere, so the same files make the same package.
		w, err := z.CreateHeader(&zip.FileHeader{Name: name, Method: zip.Store, Modified: time.Date(2020, 1, 1, 0, 0, 0, 0, time.UTC)})
		if err != nil {
			return err
		}
		in, err := blob.Reader()
		if err != nil {
			return err
		}
		_, err = io.Copy(w, in)
		if err = errors.Join(err, in.Close()); err != nil {
			return err
		}
	}
	return z.Close()
}
