package orca

import (
	"strings"
	"testing"
	"time"
)

const psTreeFixture = `
    1     0 ??
26485     1 ??
30044 26485 ttys001
30046 30044 ttys001
30058 30046 ttys001
30059 30058 ttys001
22651     1 ??
22656 22651 ttys004
22658 22656 ttys004
22675 22658 ttys004
40000 30059 ttys009
40001 40000 ttys009
`

func TestPtyOwnerNestedPtys(t *testing.T) {
	tree := ParsePSTree(psTreeFixture)
	if q := PtyOwner(tree, 30059); q != 26485 {
		t.Errorf("owner of the pane's claude: %d, want Orca's terminal host 26485", q)
	}
	if q := PtyOwner(tree, 22675); q != 22651 {
		t.Errorf("owner of tmux's claude: %d, want the tmux server 22651", q)
	}
	if q := PtyOwner(tree, 99999); q != 0 {
		t.Errorf("an unknown process has owner %d", q)
	}
}

func TestParsePSEnvDropsNestedPtys(t *testing.T) {
	tree := ParsePSTree(psTreeFixture)
	cands := ParsePSArgs(strings.Join([]string{
		"30059 S+   04:00:00 claude --resume 3029711c",
		"22675 S+   00:05:00 claude -p do-triage-a",
		"40001 S+   00:01:00 claude",
	}, "\n"), time.Now())
	owners := map[int]int{}
	for pid := range cands {
		owners[pid] = PtyOwner(tree, pid)
	}
	env := strings.Join([]string{
		"30059 claude --resume 3029711c ORCA_PANE_KEY=tab1:leaf1 TMUX=/tmp/x,0,1",
		"22675 claude -p do-triage-a TMUX=/tmp/t,22651,0 ORCA_PANE_KEY=tab1:leaf1",
		"40001 claude ORCA_PANE_KEY=tab1:leaf1",
		"26485 orca-terminal-host HOME=/Users/u",
		"22651 tmux HOME=/Users/u ORCA_PANE_KEY=tab1:leaf1",
		"40000 node pty-host.js HOME=/Users/u ORCA_PANE_KEY=tab1:leaf1",
	}, "\n")
	got := ParsePSEnv(env, cands, owners)
	if ps := got["tab1:leaf1"]; len(ps) != 1 || ps[0].pid != 30059 {
		t.Fatalf("the pane's processes: %+v, want only the claude of the pane's own pty", ps)
	}
	noEnv := strings.Replace(env, "26485 orca-terminal-host HOME=/Users/u", "26485 /usr/bin/script", 1)
	if ps := ParsePSEnv(noEnv, cands, owners)["tab1:leaf1"]; len(ps) != 0 {
		t.Errorf("taken with an owner whose environment is unknown: %+v", ps)
	}
	delete(owners, 30059)
	if ps := ParsePSEnv(env, cands, owners)["tab1:leaf1"]; len(ps) != 0 {
		t.Errorf("taken without a known owner: %+v", ps)
	}
}

func TestPaneOfNestedHost(t *testing.T) {
	if got := PaneOf("x\x00ORCA_PANE_KEY=t:l\x00"); got != "t:l" {
		t.Fatalf("PaneOf = %q", got)
	}
	if got := PaneOf("ORCA_PANE_KEY=t:l\x00HERDR_PANE_ID=h:1"); got != "" {
		t.Fatalf("nested herdr pane must be hidden, got %q", got)
	}
	if got := PaneOf("ORCA_AGENT_PANE=legacy"); got != "legacy" {
		t.Fatalf("legacy pane = %q", got)
	}
}

func TestParseEtime(t *testing.T) {
	for _, tc := range []struct {
		in   string
		want string
	}{
		{"04:00:00", "4h0m0s"},
		{"00:05:00", "5m0s"},
		{"1-02:03:04", "26h3m4s"},
	} {
		d, ok := ParseEtime(tc.in)
		if !ok || d.String() != tc.want {
			t.Errorf("ParseEtime(%q) = %v,%v want %s", tc.in, d, ok, tc.want)
		}
	}
}

func TestOrcaNativeClaudeNpmExecutable(t *testing.T) {
	const binary = "/opt/lib/node_modules/@anthropic-ai/claude-code/bin/claude.exe"
	ps := strings.Join([]string{
		"101 S+ 01:10 " + binary + " --resume example",
		"102 S+ 01:12 " + binary,
		"103 T+ 01:00 " + binary,
		"104 S  01:00 " + binary,
		"105 S+ 01:00 /opt/bin/claude.exe",
		"106 S+ 01:00 /bin/sh " + binary,
		"107 S+ 01:00 " + binary + ".old",
	}, "\n")
	got := ParsePSArgs(ps, time.Now())
	if len(got) != 2 || got[101].agent != "claude" || got[102].agent != "claude" {
		t.Errorf("expected only the two foreground Claude processes, got %v", got)
	}
	if AgentOfCmd([]string{binary}) != "" {
		t.Error("the Orca scan must not change other hosts")
	}
}
