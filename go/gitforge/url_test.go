package gitforge

import "testing"

func TestRepoWebURL(t *testing.T) {
	for in, want := range map[string]string{
		"":                                         "",
		"  https://github.com/org/repo.git/ ":      "https://github.com/org/repo",
		"oci://ghcr.io/org/charts":                 "",
		"https://github.com":                       "",
		"https://github.com//":                     "",
		"https:///org/repo":                        "",
		"https://%zz/org/repo":                     "",
		"file:///srv/git/repo":                     "",
		"/srv/git/repo":                            "",
		"git@git.example.org:org/repo.git":         "https://git.example.org/org/repo",
		"git://git.example.org/org/repo":           "https://git.example.org/org/repo",
		"http://git.example.org/org/repo":          "https://git.example.org/org/repo",
		"ssh+git://git@git.example.org/org/repo":   "https://git.example.org/org/repo",
		"https://user:pw@git.example.org/org/repo": "https://git.example.org/org/repo",
		// The web page of an https repository is on its port; an SSH or git port says nothing of it.
		"https://git.example.org:8443/org/repo":       "https://git.example.org:8443/org/repo",
		"https://git.example.org:443/org/repo":        "https://git.example.org/org/repo",
		"ssh://git@git.example.org:2222/org/repo.git": "https://git.example.org/org/repo",
		"http://gitea-http.gitea.svc:3000/org/repo":   "https://gitea-http.gitea.svc/org/repo",
		"https://[2001:db8::1]:8443/org/repo":         "https://[2001:db8::1]:8443/org/repo",
		"ssh://git@[2001:db8::1]:22/org/repo":         "https://[2001:db8::1]/org/repo",
	} {
		if got := RepoWebURL(in); got != want {
			t.Errorf("RepoWebURL(%q) = %q, want %q", in, got, want)
		}
	}
}

// The host a repository is checked against has no port, whatever its web page's address.
func TestParseRepoURLHostHasNoPort(t *testing.T) {
	for in, want := range map[string][3]string{
		"https://git.example.org:8443/group/sub/repo.git": {"git.example.org", "group/sub", "repo"},
		"https://GitHub.com/org/repo":                     {"github.com", "org", "repo"},
		"ssh://git@altssh.gitlab.com:443/org/repo":        {"gitlab.com", "org", "repo"},
		"https://[2001:db8::1]:8443/org/repo":             {"2001:db8::1", "org", "repo"},
	} {
		host, owner, name, err := ParseRepoURL(in)
		if err != nil || [3]string{host, owner, name} != want {
			t.Errorf("ParseRepoURL(%q) = %q %q %q, %v, want %q", in, host, owner, name, err, want)
		}
	}

	for _, in := range []string{"", "https://git.example.org/repo", "https://git.example.org/a//b", "https://git.example.org/a/../b", "https://git.example.org/./b"} {
		if _, _, _, err := ParseRepoURL(in); err == nil {
			t.Errorf("ParseRepoURL(%q) accepted", in)
		}
	}
}
