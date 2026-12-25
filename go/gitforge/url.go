package gitforge

import (
	"net"
	"net/url"
	"regexp"
	"strings"
)

// RepoWebURL is the https page of a repository, "" when it cannot be browsed: an OCI
// registry, a local path, or something that is not a URL. SSH forms become https on the same
// host. Credentials are dropped, and the port too unless it is an https address's own.
func RepoWebURL(repo string) string {
	host, port, path := splitRepoURL(repo)
	if host == "" {
		return ""
	}

	switch {
	case port != "":
		host = net.JoinHostPort(host, port)
	case strings.Contains(host, ":"):
		host = "[" + host + "]"
	}

	return "https://" + host + path
}

// splitRepoURL is a repository URL's host, the port its web page is on ("" for https's own) and
// its path without .git; an empty host when RepoWebURL has no page for it.
func splitRepoURL(repo string) (host, port, path string) {
	repo = strings.TrimSpace(repo)
	if repo == "" || strings.HasPrefix(repo, "oci://") {
		return "", "", ""
	}

	switch {
	case strings.Contains(repo, "://"):
		u, err := url.Parse(repo)
		if err != nil || u.Hostname() == "" {
			return "", "", ""
		}

		switch u.Scheme {
		case "https", "http", "ssh", "git", "git+ssh", "ssh+git":
		default:
			return "", "", ""
		}

		host, path = u.Hostname(), u.Path
		if u.Scheme == "https" && u.Port() != "443" {
			port = u.Port()
		}
	default:
		m := scpLikeURL.FindStringSubmatch(repo)
		if m == nil {
			return "", "", ""
		}

		host, path = m[1], "/"+m[2]
	}

	path = strings.TrimSuffix(strings.TrimRight(path, "/"), ".git")
	if path == "" || path == "/" {
		return "", "", ""
	}

	return host, port, path
}

// scpLikeURL is "git@host:org/repo.git": SSH without a scheme.
var scpLikeURL = regexp.MustCompile(`^(?:[\w.-]+@)?([\w.-]+):([^/\s].*)$`)
