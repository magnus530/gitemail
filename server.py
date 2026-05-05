#!/usr/bin/env python3

import argparse
import json
import os
import sys
from collections import deque
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from types import SimpleNamespace

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from gitemail import Graph, harvest_user, NOREPLY


def filter_email(email, include_noreply):
    return include_noreply or email.split("@")[-1] not in NOREPLY


def run_scan(params):
    args = SimpleNamespace(
        username=params.get("username", "").strip(),
        token=(params.get("token") or "").strip() or os.environ.get("GITHUB_TOKEN"),
        depth=int(params.get("depth", 1)),
        max_users=int(params.get("max_users", 50)),
        max_repos=int(params.get("max_repos", 10)),
        max_commits=int(params.get("max_commits", 30)),
        max_prs=int(params.get("max_prs", 10)),
        max_followers=int(params.get("max_followers", 50)),
        no_followers=bool(params.get("no_followers")),
        no_collaborators=bool(params.get("no_collaborators")),
        no_prs=bool(params.get("no_prs")),
        no_backfill=bool(params.get("no_backfill")),
        include_noreply=bool(params.get("include_noreply")),
        json=False,
        quiet=True,
    )
    if not args.username:
        raise ValueError("username is required")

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
        for login in backfill:
            harvest_user(login, args.token, graph, args, do_relationships=False, emails_only=True)
            visited.add(login)

    nodes = []
    for login, node in graph.nodes.items():
        emails = []
        for email in sorted(node["emails"]):
            if not filter_email(email, args.include_noreply):
                continue
            info = node["emails"][email]
            emails.append({
                "email": email,
                "names": sorted(info["names"]),
                "sources": sorted(info["sources"]),
            })
        coauthors = [c for c in node["coauthor_emails"]
                     if filter_email(c["email"], args.include_noreply)]
        nodes.append({
            "login": login,
            "name": node["name"],
            "depth": node["depth"],
            "emails": emails,
            "coauthor_emails": coauthors,
        })

    return {"nodes": nodes, "edges": graph.edges}


INDEX_HTML = r"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>gitemail — GitHub social graph</title>
<script src="https://unpkg.com/vis-network@9.1.9/standalone/umd/vis-network.min.js"></script>
<style>
  *, *::before, *::after { box-sizing: border-box; }

  :root {
    --bg: #0d1117;
    --bg-2: #161b22;
    --bg-3: #21262d;
    --border: #30363d;
    --border-strong: #484f58;
    --text: #c9d1d9;
    --text-dim: #8b949e;
    --text-muted: #6e7681;
    --accent: #58a6ff;
    --green: #238636;
    --green-h: #2ea043;
    --red: #f85149;
  }

  body {
    margin: 0;
    font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", system-ui, sans-serif;
    background: var(--bg);
    color: var(--text);
    height: 100vh;
    overflow: hidden;
    font-size: 13px;
    line-height: 1.5;
    -webkit-font-smoothing: antialiased;
  }

  .layout {
    display: grid;
    grid-template-columns: 340px 1fr 360px;
    height: 100vh;
  }

  .panel {
    overflow-y: auto;
    display: flex;
    flex-direction: column;
  }
  .panel.left { border-right: 1px solid var(--border); }
  .panel.right { border-left: 1px solid var(--border); padding: 18px 20px 24px; }

  /* Sticky navbar — only spans the left panel */
  .navbar {
    position: sticky;
    top: 0;
    z-index: 10;
    background: var(--bg-2);
    border-bottom: 1px solid var(--border);
    padding: 14px 20px;
    display: flex;
    align-items: center;
    gap: 10px;
    backdrop-filter: blur(8px);
  }
  .navbar .brand {
    display: flex;
    align-items: center;
    gap: 9px;
    font-size: 15px;
    font-weight: 700;
    letter-spacing: -0.01em;
    color: var(--text);
  }
  .navbar .brand-mark {
    width: 10px; height: 10px;
    background: var(--accent);
    border-radius: 2px;
    box-shadow: 0 0 8px rgba(88,166,255,0.55);
  }
  .navbar .tagline {
    margin-left: auto;
    font-size: 11px;
    color: var(--text-muted);
    font-weight: 500;
    letter-spacing: 0.02em;
  }

  .panel-content { padding: 18px 20px 28px; flex: 1; }

  h2 {
    font-size: 11px;
    text-transform: uppercase;
    color: var(--text-dim);
    margin: 24px 0 10px 0;
    letter-spacing: 0.08em;
    font-weight: 600;
  }
  .panel-content > h2:first-child { margin-top: 0; }

  /* Form fields */
  .field { margin-bottom: 14px; }
  .field-label {
    display: flex;
    align-items: baseline;
    justify-content: space-between;
    gap: 8px;
    margin-bottom: 7px;
    font-size: 12px;
  }
  .field-label .name { color: var(--text); font-weight: 500; }
  .field-label .val {
    color: var(--accent);
    font-variant-numeric: tabular-nums;
    font-weight: 600;
    font-size: 12px;
    background: rgba(88,166,255,0.1);
    padding: 1px 7px;
    border-radius: 10px;
  }
  .field-label .val.muted {
    color: var(--text-muted);
    background: var(--bg-3);
    font-weight: 500;
  }
  .field-hint {
    font-size: 11px;
    color: var(--text-muted);
    margin-top: 5px;
    line-height: 1.45;
  }

  input[type="text"], input[type="password"] {
    width: 100%;
    padding: 8px 10px;
    background: var(--bg-2);
    color: var(--text);
    border: 1px solid var(--border);
    border-radius: 6px;
    font: inherit;
    font-size: 13px;
    transition: border-color 0.15s, box-shadow 0.15s;
  }
  input[type="text"]:focus, input[type="password"]:focus {
    outline: none;
    border-color: var(--accent);
    box-shadow: 0 0 0 3px rgba(88,166,255,0.15);
  }
  input[type="text"]::placeholder, input[type="password"]::placeholder {
    color: var(--text-muted);
  }

  /* Sliders — colored fill driven from JS via inline background */
  input[type="range"] {
    -webkit-appearance: none;
    appearance: none;
    width: 100%;
    height: 6px;
    background: var(--border);
    border-radius: 999px;
    outline: none;
    margin: 2px 0 0;
    cursor: pointer;
    transition: box-shadow 0.15s;
  }
  input[type="range"]:focus {
    box-shadow: 0 0 0 3px rgba(88,166,255,0.18);
  }
  input[type="range"]::-webkit-slider-thumb {
    -webkit-appearance: none; appearance: none;
    width: 16px; height: 16px;
    background: #fff;
    border: 2px solid var(--accent);
    border-radius: 50%;
    cursor: pointer;
    box-shadow: 0 1px 4px rgba(0,0,0,0.5);
    transition: transform 0.1s, background 0.1s;
  }
  input[type="range"]::-webkit-slider-thumb:hover { transform: scale(1.18); }
  input[type="range"]:active::-webkit-slider-thumb { background: var(--accent); }
  input[type="range"]::-moz-range-thumb {
    width: 14px; height: 14px;
    background: #fff;
    border: 2px solid var(--accent);
    border-radius: 50%;
    cursor: pointer;
    box-shadow: 0 1px 4px rgba(0,0,0,0.5);
  }

  /* Custom checkboxes */
  .check {
    display: flex;
    align-items: center;
    gap: 10px;
    padding: 7px 0;
    font-size: 13px;
    cursor: pointer;
    color: var(--text);
    user-select: none;
    line-height: 1.4;
  }
  .check input[type="checkbox"] {
    appearance: none;
    -webkit-appearance: none;
    width: 16px; height: 16px;
    border: 1px solid var(--border-strong);
    border-radius: 4px;
    background: var(--bg-2);
    cursor: pointer;
    position: relative;
    flex-shrink: 0;
    transition: background 0.15s, border-color 0.15s;
  }
  .check input[type="checkbox"]:checked {
    background: var(--accent);
    border-color: var(--accent);
  }
  .check input[type="checkbox"]:checked::after {
    content: "";
    position: absolute;
    left: 4px; top: 1px;
    width: 5px; height: 9px;
    border: solid var(--bg);
    border-width: 0 2px 2px 0;
    transform: rotate(45deg);
  }
  .check:hover input[type="checkbox"]:not(:checked) { border-color: var(--accent); }

  /* Scan button */
  button#scanBtn {
    width: 100%;
    padding: 11px 14px;
    background: var(--green);
    color: white;
    border: 1px solid rgba(240,246,252,0.1);
    border-radius: 6px;
    font: inherit;
    font-weight: 600;
    font-size: 14px;
    cursor: pointer;
    margin-top: 22px;
    display: flex;
    align-items: center;
    justify-content: center;
    gap: 8px;
    transition: background 0.15s, transform 0.05s;
  }
  button#scanBtn:hover:not(:disabled) { background: var(--green-h); }
  button#scanBtn:active:not(:disabled) { transform: translateY(1px); }
  button#scanBtn:disabled { background: var(--bg-3); color: var(--text-dim); cursor: not-allowed; }
  #scanBtn .spinner { display: none; }
  #scanBtn.loading .spinner {
    display: inline-block;
    width: 13px; height: 13px;
    border: 2px solid rgba(255,255,255,0.3);
    border-top-color: #fff;
    border-radius: 50%;
    animation: spin 0.8s linear infinite;
  }
  #scanBtn .label::before { content: "Scan graph"; }
  #scanBtn.loading .label::before { content: "Scanning…"; }
  @keyframes spin { to { transform: rotate(360deg); } }

  #graph { width: 100%; height: 100vh; background: #010409; }

  .stats {
    font-size: 12px;
    color: var(--text-dim);
    margin-top: 14px;
    line-height: 1.6;
    padding: 10px 12px;
    background: var(--bg-2);
    border: 1px solid var(--border);
    border-radius: 6px;
  }
  .stats:empty { display: none; }
  .error {
    color: #ffa198;
    padding: 10px 12px;
    background: rgba(248,81,73,0.08);
    border: 1px solid rgba(248,81,73,0.4);
    border-radius: 6px;
    margin-top: 10px;
    font-size: 12px;
    word-break: break-word;
    line-height: 1.5;
  }

  /* Right panel content */
  .panel.right h2 { margin-top: 22px; }
  .panel.right h2:first-child { margin-top: 0; }
  .badge {
    display: inline-block;
    padding: 2px 8px;
    background: var(--bg-3);
    border-radius: 10px;
    font-size: 11px;
    margin: 0 5px 3px 0;
    color: var(--text-dim);
    font-weight: 500;
  }
  .email {
    font-family: "SF Mono", Menlo, Consolas, monospace;
    font-size: 12px;
    padding: 6px 0 2px;
    word-break: break-all;
    color: var(--text);
    line-height: 1.45;
  }
  .source {
    font-size: 11px;
    color: var(--text-muted);
    line-height: 1.55;
    padding: 1px 0;
  }
  .legend { font-size: 12px; line-height: 1.95; color: var(--text-dim); }
  .legend > div { padding: 1px 0; }
  .dot {
    width: 10px; height: 10px;
    border-radius: 50%;
    display: inline-block;
    margin-right: 9px;
    vertical-align: middle;
    box-shadow: 0 0 0 1px rgba(0,0,0,0.3);
  }
  .empty {
    color: var(--text-muted);
    font-style: italic;
    font-size: 12px;
    padding: 4px 0;
  }
  .login { font-weight: 600; color: var(--accent); }
  .login-big {
    font-size: 17px;
    font-weight: 700;
    color: var(--text);
    letter-spacing: -0.01em;
    margin-bottom: 8px;
  }
</style>
</head>
<body>
<div class="layout">
  <aside class="panel left">
    <header class="navbar">
      <div class="brand"><span class="brand-mark"></span>gitemail</div>
      <div class="tagline">github social graph</div>
    </header>

    <div class="panel-content">
      <h2>Target</h2>
      <div class="field">
        <div class="field-label"><span class="name">Username</span></div>
        <input type="text" id="username" placeholder="e.g. defunkt" autocomplete="off" autofocus>
      </div>
      <div class="field">
        <div class="field-label"><span class="name">GitHub token</span><span class="val muted">optional</span></div>
        <input type="password" id="token" placeholder="ghp_…" autocomplete="off">
        <div class="field-hint">raises rate limit 60 → 5000 req/hr</div>
      </div>

      <h2>Traversal</h2>
      <div class="field">
        <div class="field-label"><span class="name">Depth</span><span class="val" id="depthVal">1</span></div>
        <input type="range" id="depth" min="0" max="3" value="1">
      </div>
      <div class="field">
        <div class="field-label"><span class="name">Max users</span><span class="val" id="maxUsersVal">50</span></div>
        <input type="range" id="maxUsers" min="1" max="300" value="50">
      </div>

      <h2>Per-user limits</h2>
      <div class="field">
        <div class="field-label"><span class="name">Max repos</span><span class="val" id="maxReposVal">10</span></div>
        <input type="range" id="maxRepos" min="1" max="50" value="10">
      </div>
      <div class="field">
        <div class="field-label"><span class="name">Commits per repo</span><span class="val" id="maxCommitsVal">30</span></div>
        <input type="range" id="maxCommits" min="1" max="100" value="30">
      </div>
      <div class="field">
        <div class="field-label"><span class="name">PRs per repo</span><span class="val" id="maxPrsVal">10</span></div>
        <input type="range" id="maxPrs" min="0" max="50" value="10">
      </div>
      <div class="field">
        <div class="field-label"><span class="name">Followers / following</span><span class="val" id="maxFollowersVal">50</span></div>
        <input type="range" id="maxFollowers" min="0" max="200" value="50">
      </div>

      <h2>Skip</h2>
      <label class="check"><input type="checkbox" id="noFollowers"> followers / following</label>
      <label class="check"><input type="checkbox" id="noCollaborators"> collaborators</label>
      <label class="check"><input type="checkbox" id="noPrs"> PR participants</label>
      <label class="check"><input type="checkbox" id="noBackfill"> email backfill</label>

      <h2>Output</h2>
      <label class="check"><input type="checkbox" id="includeNoreply"> include @noreply addresses</label>

      <button id="scanBtn"><span class="spinner"></span><span class="label"></span></button>
      <div class="stats" id="stats"></div>
      <div class="error" id="error" style="display:none;"></div>
    </div>
  </aside>

  <main id="graph"></main>

  <aside class="panel right">
    <h2>Selected user</h2>
    <div id="detailsBody"><div class="empty">Click a node in the graph.</div></div>

    <h2>Legend</h2>
    <div class="legend">
      <div><span class="dot" style="background:#f85149"></span>seed (depth 0)</div>
      <div><span class="dot" style="background:#58a6ff"></span>depth 1</div>
      <div><span class="dot" style="background:#a371f7"></span>depth 2</div>
      <div><span class="dot" style="background:#484f58"></span>orphan / no email</div>
    </div>

    <h2>Edge types</h2>
    <div class="legend">
      <div><span class="dot" style="background:#56d364"></span>commit_author</div>
      <div><span class="dot" style="background:#7ee787"></span>commit_committer</div>
      <div><span class="dot" style="background:#79c0ff"></span>contributor</div>
      <div><span class="dot" style="background:#a371f7"></span>collaborator</div>
      <div><span class="dot" style="background:#f0883e"></span>pr_author</div>
      <div><span class="dot" style="background:#ffa657"></span>pr_reviewer</div>
      <div><span class="dot" style="background:#6e7681"></span>follows</div>
    </div>

    <h2>Tips</h2>
    <div class="legend">
      <div>• depth 0: seed only, just emails</div>
      <div>• depth 1: + immediate neighbors</div>
      <div>• depth ≥ 2 burns API quota fast</div>
      <div>• Use a token for serious runs</div>
    </div>
  </aside>
</div>

<script>
function paintSlider(el) {
  const min = parseFloat(el.min);
  const max = parseFloat(el.max);
  const pct = ((parseFloat(el.value) - min) / (max - min)) * 100;
  el.style.background =
    'linear-gradient(to right, var(--accent) 0%, var(--accent) ' + pct + '%,'
    + ' var(--border) ' + pct + '%, var(--border) 100%)';
}

const sliders = ['depth','maxUsers','maxRepos','maxCommits','maxPrs','maxFollowers'];
sliders.forEach(id => {
  const el = document.getElementById(id);
  const out = document.getElementById(id + 'Val');
  paintSlider(el);
  el.addEventListener('input', () => {
    out.textContent = el.value;
    paintSlider(el);
  });
});

let network = null;
let lastData = null;

const DEPTH_COLORS = {0:'#f85149', 1:'#58a6ff', 2:'#a371f7'};
const EDGE_COLORS = {
  commit_author: '#56d364',
  commit_committer: '#7ee787',
  contributor: '#79c0ff',
  collaborator: '#a371f7',
  pr_author: '#f0883e',
  pr_reviewer: '#ffa657',
  follows: '#6e7681',
};

function depthColor(d, hasEmail) {
  if (!hasEmail && (d == null || d > 1)) return '#484f58';
  if (d == null) return '#484f58';
  return DEPTH_COLORS[d] || '#6e7681';
}

function getParams() {
  return {
    username: document.getElementById('username').value.trim(),
    token: document.getElementById('token').value,
    depth: parseInt(document.getElementById('depth').value),
    max_users: parseInt(document.getElementById('maxUsers').value),
    max_repos: parseInt(document.getElementById('maxRepos').value),
    max_commits: parseInt(document.getElementById('maxCommits').value),
    max_prs: parseInt(document.getElementById('maxPrs').value),
    max_followers: parseInt(document.getElementById('maxFollowers').value),
    no_followers: document.getElementById('noFollowers').checked,
    no_collaborators: document.getElementById('noCollaborators').checked,
    no_prs: document.getElementById('noPrs').checked,
    no_backfill: document.getElementById('noBackfill').checked,
    include_noreply: document.getElementById('includeNoreply').checked,
  };
}

function escapeHtml(s) {
  return String(s == null ? '' : s).replace(/[&<>"']/g, c => ({
    '&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'
  }[c]));
}

function renderGraph(data) {
  lastData = data;
  const nodes = data.nodes.map(n => {
    const ec = n.emails.length;
    const cc = n.coauthor_emails.length;
    return {
      id: n.login,
      label: n.login + (ec ? '  ✉' + ec : ''),
      title: (n.name || n.login) + ' — depth ' + (n.depth ?? '?') + ' — ' + ec + ' email(s)',
      color: { background: depthColor(n.depth, ec > 0), border: '#30363d' },
      font: { color: '#c9d1d9', size: 13, face: 'system-ui' },
      shape: ec > 0 ? 'dot' : 'diamond',
      size: 10 + Math.min(ec * 2 + cc, 20),
    };
  });
  const edges = data.edges.map(e => ({
    from: e.source,
    to: e.target,
    color: { color: EDGE_COLORS[e.type] || '#484f58', opacity: 0.55, highlight: '#ffffff' },
    arrows: { to: { enabled: true, scaleFactor: 0.5 } },
    smooth: { type: 'continuous', roundness: 0.2 },
    title: e.type + (e.evidence ? ' — ' + e.evidence : ''),
    width: 1,
  }));

  const container = document.getElementById('graph');
  if (network) network.destroy();
  network = new vis.Network(container, { nodes, edges }, {
    nodes: { borderWidth: 2, borderWidthSelected: 3 },
    edges: { selectionWidth: 2 },
    physics: {
      stabilization: { iterations: 200 },
      barnesHut: { gravitationalConstant: -3000, centralGravity: 0.2, springLength: 130 },
    },
    interaction: { hover: true, tooltipDelay: 200 },
  });

  network.on('click', (params) => {
    if (params.nodes.length) {
      const node = data.nodes.find(n => n.login === params.nodes[0]);
      showDetails(node);
    }
  });
}

function showDetails(node) {
  if (!node) return;
  const inEdges = lastData.edges.filter(e => e.target === node.login);
  const outEdges = lastData.edges.filter(e => e.source === node.login);

  let h = '<div class="login-big">' + escapeHtml(node.login) + '</div>';
  h += '<span class="badge">depth ' + (node.depth ?? '?') + '</span>';
  if (node.name) h += '<div style="margin-top:6px;color:var(--text-dim);font-size:13px">' + escapeHtml(node.name) + '</div>';

  h += '<h2>Emails (' + node.emails.length + ')</h2>';
  if (!node.emails.length) h += '<div class="empty">none found</div>';
  for (const e of node.emails) {
    h += '<div class="email">' + escapeHtml(e.email) + '</div>';
    if (e.names.length) h += '<div class="source">names: ' + e.names.map(escapeHtml).join(', ') + '</div>';
    if (e.sources.length) h += '<div class="source">sources: ' + e.sources.map(escapeHtml).join(', ') + '</div>';
  }

  if (node.coauthor_emails.length) {
    const seen = new Set();
    const uniq = node.coauthor_emails.filter(c => seen.has(c.email) ? false : seen.add(c.email));
    h += '<h2>Co-author trailers (' + uniq.length + ')</h2>';
    for (const c of uniq) {
      h += '<div class="email">' + escapeHtml(c.email)
        + ' <span class="source">(' + escapeHtml(c.name) + ')</span></div>';
    }
  }

  h += '<h2>Edges (' + outEdges.length + ' out / ' + inEdges.length + ' in)</h2>';
  for (const e of outEdges) {
    h += '<div class="source">→ <span class="login">' + escapeHtml(e.target)
      + '</span> <span class="badge">' + escapeHtml(e.type) + '</span></div>';
  }
  for (const e of inEdges) {
    h += '<div class="source">← <span class="login">' + escapeHtml(e.source)
      + '</span> <span class="badge">' + escapeHtml(e.type) + '</span></div>';
  }

  document.getElementById('detailsBody').innerHTML = h;
}

async function scan() {
  const params = getParams();
  if (!params.username) { showError('username required'); return; }

  const btn = document.getElementById('scanBtn');
  btn.disabled = true;
  btn.classList.add('loading');
  hideError();
  document.getElementById('stats').textContent = 'Scanning… (this can take a while at depth ≥ 1)';

  try {
    const r = await fetch('/api/scan', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify(params),
    });
    const text = await r.text();
    let data;
    try { data = JSON.parse(text); }
    catch { throw new Error('Server returned non-JSON: ' + text.slice(0, 200)); }
    if (!r.ok || data.error) throw new Error(data.error || ('HTTP ' + r.status));
    renderGraph(data);
    const totalEmails = data.nodes.reduce((s, n) => s + n.emails.length, 0);
    const usersWithEmail = data.nodes.filter(n => n.emails.length > 0).length;
    document.getElementById('stats').textContent =
      data.nodes.length + ' users · ' + data.edges.length + ' edges · '
      + totalEmails + ' emails on ' + usersWithEmail + ' users';
  } catch (e) {
    showError(e.message);
    document.getElementById('stats').textContent = '';
  } finally {
    btn.disabled = false;
    btn.classList.remove('loading');
  }
}

function showError(msg) {
  const el = document.getElementById('error');
  el.textContent = msg;
  el.style.display = 'block';
}
function hideError() { document.getElementById('error').style.display = 'none'; }

document.getElementById('scanBtn').addEventListener('click', scan);
document.getElementById('username').addEventListener('keydown', (e) => {
  if (e.key === 'Enter') scan();
});
</script>
</body>
</html>
"""


class Handler(BaseHTTPRequestHandler):
    def log_message(self, fmt, *args):
        sys.stderr.write(f"[{self.address_string()}] {fmt % args}\n")

    def _send(self, code, body, ctype="application/json; charset=utf-8"):
        if isinstance(body, str):
            body = body.encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if self.path in ("/", "/index.html"):
            self._send(200, INDEX_HTML, "text/html; charset=utf-8")
        else:
            self._send(404, json.dumps({"error": "not found"}))

    def do_POST(self):
        if self.path != "/api/scan":
            self._send(404, json.dumps({"error": "not found"}))
            return
        length = int(self.headers.get("Content-Length", 0))
        try:
            params = json.loads(self.rfile.read(length).decode("utf-8")) if length else {}
        except json.JSONDecodeError as e:
            self._send(400, json.dumps({"error": f"invalid JSON: {e}"}))
            return
        try:
            result = run_scan(params)
        except ValueError as e:
            self._send(400, json.dumps({"error": str(e)}))
            return
        except Exception as e:
            sys.stderr.write(f"[!] scan failed: {type(e).__name__}: {e}\n")
            self._send(500, json.dumps({"error": f"{type(e).__name__}: {e}"}))
            return
        self._send(200, json.dumps(result))


def main():
    p = argparse.ArgumentParser(description="Web GUI for gitemail")
    p.add_argument("--host", default="127.0.0.1")
    p.add_argument("--port", type=int, default=8000)
    args = p.parse_args()

    server = ThreadingHTTPServer((args.host, args.port), Handler)
    sys.stderr.write(f"gitemail web GUI: http://{args.host}:{args.port}\n")
    sys.stderr.write("Ctrl+C to stop.\n")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        sys.stderr.write("\nshutting down\n")
        server.server_close()


if __name__ == "__main__":
    main()
