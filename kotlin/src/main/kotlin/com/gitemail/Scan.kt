package com.gitemail

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

@Serializable
data class ScanParams(
    val username: String = "",
    val token: String? = null,
    val depth: Int = 1,
    val max_users: Int = 50,
    val max_repos: Int = 10,
    val max_commits: Int = 30,
    val max_prs: Int = 10,
    val max_followers: Int = 50,
    val no_followers: Boolean = false,
    val no_collaborators: Boolean = false,
    val no_prs: Boolean = false,
    val no_backfill: Boolean = false,
    val include_noreply: Boolean = false,
)

@Serializable
data class EmailRecord(val email: String, val names: List<String>, val sources: List<String>)

@Serializable
data class CoauthorRecord(val email: String, val name: String, val repo: String)

@Serializable
data class GraphNode(
    val login: String,
    val name: String?,
    val depth: Int?,
    val emails: List<EmailRecord>,
    val coauthor_emails: List<CoauthorRecord>,
)

@Serializable
data class GraphEdge(
    val source: String,
    val target: String,
    val type: String,
    val evidence: String?,
)

@Serializable
data class GraphResult(val nodes: List<GraphNode>, val edges: List<GraphEdge>)

class ScanError(message: String) : RuntimeException(message)

private val NOREPLY = setOf("users.noreply.github.com")
private val COAUTHOR_RE = Regex("""(?im)^Co-authored-by:\s*([^<]+?)\s*<([^>]+)>\s*$""")

private class EmailInfo {
    val names = mutableSetOf<String>()
    val sources = mutableSetOf<String>()
}

private val EDGE_PRIORITY = mapOf(
    "follows" to 1,
    "pr_reviewer" to 2,
    "pr_author" to 3,
    "contributor" to 4,
    "collaborator" to 5,
    "commit_committer" to 6,
    "commit_author" to 7,
)

private class MutableEdge(val source: String, val target: String) {
    val types = LinkedHashSet<String>()
    val evidence = mutableListOf<String>()

    fun toGraphEdge(): GraphEdge {
        val strongest = types.maxByOrNull { EDGE_PRIORITY[it] ?: 0 } ?: types.firstOrNull() ?: ""
        val ev = when {
            evidence.isEmpty() -> null
            evidence.size == 1 -> evidence[0]
            else -> "${evidence.first()} (+${evidence.size - 1} more)"
        }
        return GraphEdge(source, target, strongest, ev)
    }
}

private class GraphBuilder {
    val nodes = LinkedHashMap<String, NodeBuilder>()
    private val edgeMap = LinkedHashMap<String, MutableEdge>()

    val edges: List<GraphEdge>
        get() = edgeMap.values.map { it.toGraphEdge() }

    fun addUser(login: String, depth: Int? = null, profile: JsonObject? = null): NodeBuilder? {
        if (login.isBlank()) return null
        val n = nodes.getOrPut(login) { NodeBuilder(login) }
        if (depth != null && (n.depth == null || depth < (n.depth ?: Int.MAX_VALUE))) n.depth = depth
        profile?.str("name")?.takeIf { it.isNotBlank() }?.let { n.name = it }
        return n
    }

    fun addEmail(login: String, email: String?, name: String?, source: String) {
        if (email == null || "@" !in email) return
        val n = nodes[login] ?: return
        val key = email.trim().lowercase()
        val info = n.emails.getOrPut(key) { EmailInfo() }
        info.sources += source
        name?.trim()?.takeIf { it.isNotEmpty() }?.let { info.names += it }
    }

    fun addCoauthor(login: String, email: String?, name: String?, repo: String) {
        if (email == null || "@" !in email) return
        val n = nodes[login] ?: return
        n.coauthorEmails += CoauthorRecord(email.trim().lowercase(), (name ?: "").trim(), repo)
    }

    /**
     * Adds (or upgrades) an edge between [src] and [tgt]. Multiple calls with the same
     * (src, tgt) pair fold into a single edge: the strongest relationship type wins for
     * display, and evidence strings are aggregated.
     */
    fun addEdge(src: String, tgt: String, rel: String, evidence: String?) {
        if (src.isBlank() || tgt.isBlank() || src == tgt) return
        val key = "$src|$tgt"
        val e = edgeMap.getOrPut(key) { MutableEdge(src, tgt) }
        e.types += rel
        if (evidence != null && evidence !in e.evidence) e.evidence += evidence
    }
}

private class NodeBuilder(val login: String) {
    var name: String? = null
    var depth: Int? = null
    val emails = LinkedHashMap<String, EmailInfo>()
    val coauthorEmails = mutableListOf<CoauthorRecord>()
}

private fun filterEmail(email: String, includeNoreply: Boolean): Boolean {
    val domain = email.substringAfterLast('@', "")
    return includeNoreply || domain !in NOREPLY
}

private fun harvestProfile(user: String, token: String?, g: GraphBuilder): Boolean {
    val data = Github.get("/users/$user", token) as? JsonObject ?: return false
    g.addUser(user, profile = data)
    val email = data.str("email")
    if (!email.isNullOrBlank()) g.addEmail(user, email, data.str("name"), "profile")
    return true
}

private fun harvestEvents(user: String, token: String?, g: GraphBuilder, maxPages: Int = 2) {
    for (page in 1..maxPages) {
        val data = Github.get(
            "/users/$user/events/public",
            token,
            mapOf("per_page" to 100, "page" to page),
        ) as? JsonArray ?: break
        for (ev in data) {
            val o = ev as? JsonObject ?: continue
            if (o.str("type") != "PushEvent") continue
            val repoName = o.obj("repo")?.str("name") ?: "?"
            val commits = o.obj("payload")?.arr("commits") ?: continue
            for (c in commits) {
                val co = c as? JsonObject ?: continue
                val author = co.obj("author")
                g.addEmail(user, author?.str("email"), author?.str("name"), "event:$repoName")
            }
        }
        if (data.size < 100) break
    }
}

private fun harvestCommits(
    user: String,
    repoFull: String,
    token: String?,
    g: GraphBuilder,
    maxCommits: Int,
    discovered: MutableSet<String>,
    addEdges: Boolean = true,
) {
    val perPage = minOf(maxCommits, 100)
    val commits = Github.page(
        "/repos/$repoFull/commits",
        token,
        mapOf("author" to user),
        perPage = perPage,
    )
    for ((i, c) in commits.withIndex()) {
        if (i >= maxCommits) break
        val co = c as? JsonObject ?: continue
        val commit = co.obj("commit") ?: continue
        for (role in listOf("author", "committer")) {
            val p = commit.obj(role)
            g.addEmail(user, p?.str("email"), p?.str("name"), "commit:$repoFull")
        }
        val msg = commit.str("message").orEmpty()
        for (m in COAUTHOR_RE.findAll(msg)) {
            g.addCoauthor(user, m.groupValues[2], m.groupValues[1], repoFull)
        }
        if (!addEdges) continue
        val aLogin = co.obj("author")?.str("login")
        val cLogin = co.obj("committer")?.str("login")
        if (!aLogin.isNullOrBlank() && aLogin != user) {
            g.addEdge(user, aLogin, "commit_author", repoFull)
            discovered += aLogin
        }
        if (!cLogin.isNullOrBlank() && cLogin != user && cLogin != aLogin) {
            g.addEdge(user, cLogin, "commit_committer", repoFull)
            discovered += cLogin
        }
    }
}

private fun harvestListedUsers(
    user: String,
    path: String,
    rel: String,
    evidence: String?,
    token: String?,
    g: GraphBuilder,
    discovered: MutableSet<String>,
) {
    for (u in Github.page(path, token)) {
        val login = (u as? JsonObject)?.str("login") ?: continue
        if (login != user) {
            g.addEdge(user, login, rel, evidence)
            discovered += login
        }
    }
}

private fun harvestPulls(
    user: String,
    repoFull: String,
    token: String?,
    g: GraphBuilder,
    maxPrs: Int,
    discovered: MutableSet<String>,
) {
    val pulls = Github.page(
        "/repos/$repoFull/pulls",
        token,
        mapOf("state" to "all"),
        perPage = minOf(maxPrs, 100),
    )
    for ((i, pr) in pulls.withIndex()) {
        if (i >= maxPrs) break
        val po = pr as? JsonObject ?: continue
        val n = po.int("number")
        val evidence = "$repoFull#$n"
        val author = po.obj("user")?.str("login")
        if (!author.isNullOrBlank() && author != user) {
            g.addEdge(user, author, "pr_author", evidence)
            discovered += author
        }
        val reviewers = po.arr("requested_reviewers") ?: continue
        for (r in reviewers) {
            val login = (r as? JsonObject)?.str("login") ?: continue
            if (login != user) {
                g.addEdge(user, login, "pr_reviewer", evidence)
                discovered += login
            }
        }
    }
}

private fun harvestFollowEdges(
    user: String,
    incoming: Boolean,
    token: String?,
    g: GraphBuilder,
    maxN: Int,
    discovered: MutableSet<String>,
) {
    val path = if (incoming) "/users/$user/followers" else "/users/$user/following"
    val items = Github.page(path, token, perPage = minOf(maxN, 100))
    for ((i, u) in items.withIndex()) {
        if (i >= maxN) break
        val login = (u as? JsonObject)?.str("login") ?: continue
        if (login != user) {
            if (incoming) g.addEdge(login, user, "follows", null)
            else g.addEdge(user, login, "follows", null)
            discovered += login
        }
    }
}

private fun harvestUser(
    user: String,
    p: ScanParams,
    g: GraphBuilder,
    doRel: Boolean,
    emailsOnly: Boolean = false,
): Set<String> {
    val discovered = mutableSetOf<String>()
    if (!harvestProfile(user, p.token, g)) return discovered
    harvestEvents(user, p.token, g)

    val rawRepos = Github.page(
        "/users/$user/repos",
        p.token,
        mapOf("type" to "owner", "sort" to "pushed"),
    )
    val repos = rawRepos
        .mapNotNull { it as? JsonObject }
        .filter { it.bool("fork") != true }
        .take(p.max_repos)

    for (r in repos) {
        val repoFull = r.str("full_name") ?: continue
        harvestCommits(user, repoFull, p.token, g, p.max_commits, discovered, addEdges = !emailsOnly)
        if (doRel && !emailsOnly) {
            harvestListedUsers(
                user, "/repos/$repoFull/contributors", "contributor", repoFull, p.token, g, discovered,
            )
            if (!p.no_collaborators) {
                harvestListedUsers(
                    user, "/repos/$repoFull/collaborators", "collaborator", repoFull, p.token, g, discovered,
                )
            }
            if (!p.no_prs) {
                harvestPulls(user, repoFull, p.token, g, p.max_prs, discovered)
            }
        }
    }
    if (doRel && !emailsOnly && !p.no_followers) {
        harvestFollowEdges(user, incoming = true, p.token, g, p.max_followers, discovered)
        harvestFollowEdges(user, incoming = false, p.token, g, p.max_followers, discovered)
    }
    return discovered
}

fun runScan(input: ScanParams): GraphResult {
    val username = input.username.trim()
    if (username.isBlank()) throw ScanError("username is required")
    val token = input.token?.trim()?.takeIf { it.isNotEmpty() } ?: System.getenv("GITHUB_TOKEN")
    val p = input.copy(username = username, token = token)

    val g = GraphBuilder()
    g.addUser(p.username, depth = 0)

    val queue: ArrayDeque<Pair<String, Int>> = ArrayDeque()
    queue.addLast(p.username to 0)
    val visited = mutableSetOf<String>()

    while (queue.isNotEmpty()) {
        val (user, depth) = queue.removeFirst()
        if (user in visited) continue
        visited += user
        val doRel = depth < p.depth
        val discovered = harvestUser(user, p, g, doRel)
        for (d in discovered) {
            if (d !in g.nodes) {
                if (g.nodes.size >= p.max_users) continue
                g.addUser(d, depth = depth + 1)
            }
            if (d !in visited && depth + 1 <= p.depth) {
                queue.addLast(d to (depth + 1))
            }
        }
    }

    if (!p.no_backfill) {
        val backfill = g.nodes.keys.filter { it !in visited }.toList()
        for (login in backfill) {
            harvestUser(login, p, g, doRel = false, emailsOnly = true)
            visited += login
        }
    }

    val outNodes = g.nodes.values.map { n ->
        val emails = n.emails.entries
            .filter { filterEmail(it.key, p.include_noreply) }
            .sortedBy { it.key }
            .map { (e, info) -> EmailRecord(e, info.names.sorted(), info.sources.sorted()) }
        val coauthors = n.coauthorEmails.filter { filterEmail(it.email, p.include_noreply) }
        GraphNode(n.login, n.name, n.depth, emails, coauthors)
    }
    return GraphResult(outNodes, g.edges.toList())
}
