#!/usr/bin/env python3

import argparse
import json
import os
import re
import sys
from collections import defaultdict, deque
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

API = "https://api.github.com"
NOREPLY = {"users.noreply.github.com"}
COAUTHOR_RE = re.compile(
    r"^Co-authored-by:\s*([^<]+?)\s*<([^>]+)>\s*$",
    re.IGNORECASE | re.MULTILINE,
)


def gh_get(path, token=None, params=None):
    url = f"{API}{path}"
    if params:
        url += "?" + urlencode(params)
    headers = {
        "Accept": "application/vnd.github+json",
        "User-Agent": "gitemail",
        "X-GitHub-Api-Version": "2022-11-28",
    }
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = Request(url, headers=headers)
    try:
        with urlopen(req, timeout=20) as resp:
            return json.loads(resp.read().decode())
    except HTTPError as e:
        body = ""
        try:
            body = e.read().decode(errors="ignore").lower()
        except Exception:
            pass
        if e.code == 403 and ("rate limit" in body or "secondary rate" in body):
            print(f"[!] Rate limited on {path} — set GITHUB_TOKEN or wait", file=sys.stderr)
        elif e.code == 404:
            return None
        elif e.code != 403:
            print(f"[!] HTTP {e.code} on {path}", file=sys.stderr)
        return None
    except URLError as e:
        print(f"[!] Network error on {path}: {e}", file=sys.stderr)
        return None
    except Exception as e:
        print(f"[!] {type(e).__name__} on {path}: {e}", file=sys.stderr)
        return None


def gh_page(path, token=None, params=None, per_page=100):
    p = dict(params or {})
    p["per_page"] = per_page
    p["page"] = 1
    return gh_get(path, token, p) or []


class Graph:
    def __init__(self):
        self.nodes = {}
        self.edges = []
        self._edge_keys = set()

    def add_user(self, login, depth=None, profile=None):
        if not login:
            return None
        node = self.nodes.get(login)
        if node is None:
            node = {
                "login": login,
                "name": None,
                "depth": depth,
                "emails": defaultdict(lambda: {"names": set(), "sources": set()}),
                "coauthor_emails": [],
            }
            self.nodes[login] = node
        else:
            if depth is not None and (node["depth"] is None or depth < node["depth"]):
                node["depth"] = depth
        if profile and profile.get("name"):
            node["name"] = profile["name"]
        return node

    def add_email(self, login, email, name, source):
        if not email or "@" not in email:
            return
        node = self.nodes.get(login)
        if not node:
            return
        email = email.strip().lower()
        e = node["emails"][email]
        e["sources"].add(source)
        if name:
            e["names"].add(name.strip())

    def add_coauthor(self, login, email, name, repo):
        node = self.nodes.get(login)
        if not node or not email or "@" not in email:
            return
        node["coauthor_emails"].append({
            "email": email.strip().lower(),
            "name": (name or "").strip(),
            "repo": repo,
        })

    def add_edge(self, src, tgt, rel, evidence=None):
        if not src or not tgt or src == tgt:
            return
        key = (src, tgt, rel, evidence)
        if key in self._edge_keys:
            return
        self._edge_keys.add(key)
        self.edges.append({"source": src, "target": tgt, "type": rel, "evidence": evidence})


def harvest_profile(user, token, graph):
    data = gh_get(f"/users/{user}", token)
    if not data:
        return False
    graph.add_user(user, profile=data)
    if data.get("email"):
        graph.add_email(user, data["email"], data.get("name"), "profile")
    return True


def harvest_events(user, token, graph, max_pages=2):
    for page in range(1, max_pages + 1):
        data = gh_get(f"/users/{user}/events/public", token, {"per_page": 100, "page": page})
        if not data:
            break
        for ev in data:
            if ev.get("type") != "PushEvent":
                continue
            repo_name = ev.get("repo", {}).get("name", "?")
            for c in ev.get("payload", {}).get("commits", []) or []:
                a = c.get("author") or {}
                graph.add_email(user, a.get("email"), a.get("name"), f"event:{repo_name}")
        if len(data) < 100:
            break


def harvest_commits(user, repo_full, token, graph, max_commits, discovered, add_edges=True):
    commits = gh_page(
        f"/repos/{repo_full}/commits", token,
        {"author": user}, per_page=min(max_commits, 100),
    )
    for c in commits[:max_commits]:
        commit = c.get("commit") or {}
        for role in ("author", "committer"):
            p = commit.get(role) or {}
            graph.add_email(user, p.get("email"), p.get("name"), f"commit:{repo_full}")
        msg = commit.get("message") or ""
        for m in COAUTHOR_RE.finditer(msg):
            graph.add_coauthor(user, m.group(2), m.group(1), repo_full)
        if not add_edges:
            continue
        a = c.get("author") or {}
        cm = c.get("committer") or {}
        a_login = a.get("login") if isinstance(a, dict) else None
        c_login = cm.get("login") if isinstance(cm, dict) else None
        if a_login and a_login != user:
            graph.add_edge(user, a_login, "commit_author", repo_full)
            discovered.add(a_login)
        if c_login and c_login != user and c_login != a_login:
            graph.add_edge(user, c_login, "commit_committer", repo_full)
            discovered.add(c_login)


def harvest_contributors(user, repo_full, token, graph, discovered):
    items = gh_page(f"/repos/{repo_full}/contributors", token)
    for u in items or []:
        login = u.get("login")
        if login and login != user:
            graph.add_edge(user, login, "contributor", repo_full)
            discovered.add(login)


def harvest_collaborators(user, repo_full, token, graph, discovered):
    items = gh_page(f"/repos/{repo_full}/collaborators", token)
    for u in items or []:
        login = u.get("login")
        if login and login != user:
            graph.add_edge(user, login, "collaborator", repo_full)
            discovered.add(login)


def harvest_pulls(user, repo_full, token, graph, max_prs, discovered):
    pulls = gh_page(
        f"/repos/{repo_full}/pulls", token,
        {"state": "all"}, per_page=min(max_prs, 100),
    )
    for pr in (pulls or [])[:max_prs]:
        n = pr.get("number")
        evidence = f"{repo_full}#{n}"
        author = (pr.get("user") or {}).get("login")
        if author and author != user:
            graph.add_edge(user, author, "pr_author", evidence)
            discovered.add(author)
        for r in pr.get("requested_reviewers") or []:
            login = r.get("login")
            if login and login != user:
                graph.add_edge(user, login, "pr_reviewer", evidence)
                discovered.add(login)


def harvest_followers(user, token, graph, max_n, discovered):
    items = gh_page(f"/users/{user}/followers", token, per_page=min(max_n, 100))
    for u in (items or [])[:max_n]:
        login = u.get("login")
        if login and login != user:
            graph.add_edge(login, user, "follows")
            discovered.add(login)


def harvest_following(user, token, graph, max_n, discovered):
    items = gh_page(f"/users/{user}/following", token, per_page=min(max_n, 100))
    for u in (items or [])[:max_n]:
        login = u.get("login")
        if login and login != user:
            graph.add_edge(user, login, "follows")
            discovered.add(login)


def harvest_user(user, token, graph, args, do_relationships, emails_only=False):
    """Harvest emails (always) and optionally relationships for `user`.

    emails_only=True forces a depth-0 pass: profile + events + commits, but no
    edges added and no new logins discovered. Used for backfill on graph nodes
    that were referenced by edges but never traversed.
    """
    discovered = set()
    if not harvest_profile(user, token, graph):
        return discovered
    harvest_events(user, token, graph)

    repos = gh_page(f"/users/{user}/repos", token, {"type": "owner", "sort": "pushed"})
    repos = [r for r in (repos or []) if not r.get("fork")][:args.max_repos]

    for repo in repos:
        full = repo["full_name"]
        harvest_commits(user, full, token, graph, args.max_commits, discovered, add_edges=not emails_only)
        if do_relationships and not emails_only:
            harvest_contributors(user, full, token, graph, discovered)
            if not args.no_collaborators:
                harvest_collaborators(user, full, token, graph, discovered)
            if not args.no_prs:
                harvest_pulls(user, full, token, graph, args.max_prs, discovered)

    if do_relationships and not emails_only and not args.no_followers:
        harvest_followers(user, token, graph, args.max_followers, discovered)
        harvest_following(user, token, graph, args.max_followers, discovered)

    return discovered


def filter_email(email, args):
    return args.include_noreply or email.split("@")[-1] not in NOREPLY


def render_text(graph, args):
    print(f"Graph: {len(graph.nodes)} users, {len(graph.edges)} edges\n")
    sort_key = lambda kv: ((kv[1]["depth"] if kv[1]["depth"] is not None else 99), kv[0])
    for login, node in sorted(graph.nodes.items(), key=sort_key):
        depth = node["depth"]
        marker = "*" if depth == 0 else " "
        name = node["name"] or ""
        print(f"{marker} {login} (d{depth}) {name}")
        for email in sorted(node["emails"]):
            if filter_email(email, args):
                print(f"      {email}")
        seen = set()
        for c in node["coauthor_emails"]:
            if c["email"] in seen or not filter_email(c["email"], args):
                continue
            seen.add(c["email"])
            print(f"      [coauthor] {c['email']} ({c['name']})")
        print()


def render_json(graph, args):
    nodes = []
    for login, node in graph.nodes.items():
        emails = []
        for email in sorted(node["emails"]):
            if not filter_email(email, args):
                continue
            info = node["emails"][email]
            emails.append({
                "email": email,
                "names": sorted(info["names"]),
                "sources": sorted(info["sources"]),
            })
        coauthors = [c for c in node["coauthor_emails"] if filter_email(c["email"], args)]
        nodes.append({
            "login": login,
            "name": node["name"],
            "depth": node["depth"],
            "emails": emails,
            "coauthor_emails": coauthors,
        })
    return json.dumps({"nodes": nodes, "edges": graph.edges}, indent=2)


USAGE_EPILOG = """\
Discovery sources (per user):
  profile email           GET /users/{u}
  push events             GET /users/{u}/events/public      (PushEvent commit emails)
  owned repo commits      GET /repos/{r}/commits?author={u} (author/committer + co-author trailers)
  contributors            GET /repos/{r}/contributors
  collaborators           GET /repos/{r}/collaborators       (often 403 unless admin)
  PR authors / reviewers  GET /repos/{r}/pulls?state=all
  followers / following   GET /users/{u}/followers, /following

BFS:
  depth 0  seed user only, no graph (just emails)
  depth 1  seed + immediate neighbors (default)
  depth 2  + neighbors-of-neighbors  (warning: API-heavy, even with a token)

Backfill (default ON, disable with --no-backfill):
  After BFS, every graph node the BFS did not traverse (e.g. discovered as
  a commit author/committer on a depth-1 user's repo) gets a depth-0 email
  pass: profile + push events + own-repo commits. No new edges are added.

Rate limits:
  unauthenticated  60 req/hr
  with token       5000 req/hr  (export GITHUB_TOKEN=ghp_...)
  search endpoints and secondary limits apply separately

Examples:
  # seed-only email dump (no graph traversal)
  gitemail.py torvalds --depth 0

  # 1-hop social graph, text output
  GITHUB_TOKEN=ghp_xxx gitemail.py defunkt

  # 1-hop graph as JSON for Gephi/Cytoscape, drop noisy follower edges
  GITHUB_TOKEN=ghp_xxx gitemail.py defunkt --no-followers --json > graph.json

  # 2-hop, capped tight to stay inside the rate budget
  GITHUB_TOKEN=ghp_xxx gitemail.py defunkt \\
      --depth 2 --max-users 100 --max-repos 5 --max-prs 5 \\
      --no-collaborators --no-followers -q --json > graph.json

  # include @users.noreply.github.com (filtered by default)
  gitemail.py defunkt --include-noreply

Output (text mode):
  * <login> (d0) <name>     seed user, marked with *
    <login> (d1) <name>     discovered at depth 1
        <email>             harvested email
        [coauthor] <email>  co-author trailer (orphan, no login resolved)

Output (--json):
  {"nodes": [{login, name, depth, emails:[{email,names,sources}], coauthor_emails:[...]}],
   "edges": [{source, target, type, evidence}]}

Edge types: commit_author, commit_committer, contributor, collaborator,
            pr_author, pr_reviewer, follows
"""


def main():
    p = argparse.ArgumentParser(
        prog="gitemail.py",
        description="GitHub social-graph + email harvester. "
                    "BFS from a seed username, harvest emails on each user reached.",
        epilog=USAGE_EPILOG,
        formatter_class=argparse.RawDescriptionHelpFormatter,
    )
    p.add_argument("username", help="Seed GitHub username")
    p.add_argument("--token", default=os.environ.get("GITHUB_TOKEN"), help="GitHub PAT (or GITHUB_TOKEN env)")
    p.add_argument("--depth", type=int, default=1, help="BFS depth (default 1; 0 = seed only)")
    p.add_argument("--max-users", type=int, default=50, help="Hard cap on graph size (default 50)")
    p.add_argument("--max-repos", type=int, default=10, help="Repos scanned per user (default 10)")
    p.add_argument("--max-commits", type=int, default=30, help="Commits per repo (default 30)")
    p.add_argument("--max-prs", type=int, default=10, help="PRs per repo (default 10)")
    p.add_argument("--max-followers", type=int, default=50, help="Followers/following per user (default 50)")
    p.add_argument("--no-followers", action="store_true")
    p.add_argument("--no-collaborators", action="store_true")
    p.add_argument("--no-prs", action="store_true")
    p.add_argument("--no-backfill", action="store_true",
                   help="Skip the depth-0 email backfill on graph nodes the BFS didn't traverse")
    p.add_argument("--include-noreply", action="store_true", help="Include @users.noreply.github.com")
    p.add_argument("--json", action="store_true", help="Output graph JSON")
    p.add_argument("-q", "--quiet", action="store_true", help="Suppress progress on stderr")
    args = p.parse_args()

    graph = Graph()
    graph.add_user(args.username, depth=0)
    queue = deque([(args.username, 0)])
    visited = set()

    while queue:
        user, depth = queue.popleft()
        if user in visited:
            continue
        visited.add(user)
        do_rel = depth < args.depth
        if not args.quiet:
            print(
                f"[*] depth={depth} user={user} "
                f"(graph: {len(graph.nodes)} nodes, {len(graph.edges)} edges)",
                file=sys.stderr,
            )
        discovered = harvest_user(user, args.token, graph, args, do_relationships=do_rel)
        for d in discovered:
            if d not in graph.nodes:
                if len(graph.nodes) >= args.max_users:
                    continue
                graph.add_user(d, depth=depth + 1)
            if d not in visited and depth + 1 <= args.depth:
                queue.append((d, depth + 1))

    if not args.no_backfill:
        backfill = [login for login in graph.nodes if login not in visited]
        for i, login in enumerate(backfill, 1):
            if not args.quiet:
                print(
                    f"[*] backfill {i}/{len(backfill)} user={login} "
                    f"(graph: {len(graph.nodes)} nodes)",
                    file=sys.stderr,
                )
            harvest_user(login, args.token, graph, args, do_relationships=False, emails_only=True)
            visited.add(login)

    if args.json:
        print(render_json(graph, args))
    else:
        render_text(graph, args)


if __name__ == "__main__":
    main()
