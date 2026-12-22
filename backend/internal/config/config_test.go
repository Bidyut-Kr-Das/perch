package config

import (
	"slices"
	"testing"
)

func TestAccessCodes(t *testing.T) {
	t.Setenv("ACCESS_CODES", " code-of-ann, ,code-of-bob,")
	if got := Load().AccessCodes; !slices.Equal(got, []string{"code-of-ann", "code-of-bob"}) {
		t.Errorf("%q", got)
	}
	t.Setenv("ACCESS_CODES", " , ")
	if got := Load().AccessCodes; len(got) != 0 {
		t.Errorf("blank: %q", got)
	}
}
