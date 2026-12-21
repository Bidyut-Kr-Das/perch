package auth

import (
	"strings"
	"testing"
)

func TestValidSecret(t *testing.T) {
	good := strings.Repeat("aZ0_-", 9)[:43]
	for s, want := range map[string]bool{
		good:            true,
		good[:42]:       false,
		good + "a":      false,
		good[:42] + "+": false,
		good[:42] + "=": false,
		"":              false,
	} {
		if ValidSecret(s) != want {
			t.Errorf("ValidSecret(%q) = %v", s, !want)
		}
	}
}
