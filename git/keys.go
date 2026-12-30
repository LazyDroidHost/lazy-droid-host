package main

import (
	"crypto/ed25519"
	"crypto/rand"
	"encoding/pem"
	"errors"
	"strings"

	"golang.org/x/crypto/ssh"
)

func newKey(comment string) (answer, error) {
	_, key, err := ed25519.GenerateKey(rand.Reader)
	if err != nil {
		return answer{}, err
	}
	return keyPair(key, comment)
}

// readKey takes a key that the user has already, and removes its passphrase.
func readKey(text, passphrase, comment string) (answer, error) {
	text = strings.TrimSpace(strings.ReplaceAll(text, "\r", "")) + "\n"
	key, err := ssh.ParseRawPrivateKey([]byte(text))
	var locked *ssh.PassphraseMissingError
	if errors.As(err, &locked) {
		if passphrase == "" {
			return answer{}, &failure{badKey, "passphrase", ""}
		}
		if key, err = ssh.ParseRawPrivateKeyWithPassphrase([]byte(text), []byte(passphrase)); err != nil {
			return answer{}, &failure{badKey, "wrong-passphrase", ""}
		}
	}
	if err != nil {
		return answer{}, &failure{badKey, "unreadable", ""}
	}
	return keyPair(key, comment)
}

func keyPair(key any, comment string) (answer, error) {
	// ParseRawPrivateKey gives a pointer for Ed25519, and everything else here wants the key itself.
	if pointer, ok := key.(*ed25519.PrivateKey); ok {
		key = *pointer
	}
	signer, err := ssh.NewSignerFromKey(key)
	if err != nil {
		return answer{}, &failure{badKey, "unreadable", ""}
	}
	block, err := ssh.MarshalPrivateKey(key, comment)
	if err != nil {
		return answer{}, err
	}
	public := strings.TrimSpace(string(ssh.MarshalAuthorizedKey(signer.PublicKey())))
	if comment != "" {
		public += " " + comment
	}
	return answer{Private: string(pem.EncodeToMemory(block)), Public: public}, nil
}
