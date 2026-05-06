package com.gitemail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun DetailsPanel(
    graph: GraphResult?,
    selectedLogin: String?,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .background(MaterialTheme.colorScheme.background)
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        val node = graph?.nodes?.firstOrNull { it.login == selectedLogin }
        if (node != null) {
            Text(
                node.login,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Spacer(Modifier.height(6.dp))
            Badge("depth ${node.depth ?: "?"}")
            if (!node.name.isNullOrBlank()) {
                Spacer(Modifier.height(8.dp))
                Text(
                    node.name,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                )
            }

            SectionHeader("Emails (${node.emails.size})")
            if (node.emails.isEmpty()) {
                Text(
                    "none found",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontStyle = FontStyle.Italic,
                    fontSize = 12.sp,
                )
            }
            for (e in node.emails) {
                Text(
                    e.email,
                    fontSize = 12.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.padding(top = 4.dp),
                )
                if (e.names.isNotEmpty()) {
                    Sub("names: " + e.names.joinToString(", "))
                }
                if (e.sources.isNotEmpty()) {
                    Sub("sources: " + e.sources.joinToString(", "))
                }
            }

            if (node.coauthor_emails.isNotEmpty()) {
                val seen = HashSet<String>()
                val uniq = node.coauthor_emails.filter { seen.add(it.email) }
                SectionHeader("Co-author trailers (${uniq.size})")
                for (c in uniq) {
                    Text(
                        buildAnnotatedString {
                            append(c.email)
                            if (c.name.isNotBlank()) {
                                withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) {
                                    append("  (${c.name})")
                                }
                            }
                        },
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }
            }

            val outEdges = graph!!.edges.filter { it.source == node.login }
            val inEdges = graph.edges.filter { it.target == node.login }
            SectionHeader("Edges (${outEdges.size} out / ${inEdges.size} in)")
            for (e in outEdges) EdgeRow("→ ${e.target}", e.type)
            for (e in inEdges) EdgeRow("← ${e.source}", e.type)
        } else {
            SectionHeader("Selected user", topSpacer = false)
            Text(
                "Click a node in the graph.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                fontStyle = FontStyle.Italic,
                fontSize = 12.sp,
            )
            Legend()
        }

        if (graph != null && graph.nodes.isNotEmpty()) {
            AllEmailsSection(graph)
        }
    }
}

private fun isNoreply(email: String): Boolean =
    email.substringAfterLast('@', "").equals("users.noreply.github.com", ignoreCase = true)

@Composable
private fun AllEmailsSection(graph: GraphResult) {
    val byEmail = LinkedHashMap<String, LinkedHashSet<String>>()
    for (n in graph.nodes) {
        for (e in n.emails) {
            if (isNoreply(e.email)) continue
            byEmail.getOrPut(e.email) { LinkedHashSet() } += n.login
        }
        for (c in n.coauthor_emails) {
            if (isNoreply(c.email)) continue
            byEmail.getOrPut(c.email) { LinkedHashSet() } += n.login
        }
    }
    val sorted = byEmail.entries.sortedBy { it.key }

    SectionHeader("All emails (${sorted.size})")
    if (sorted.isEmpty()) {
        Text(
            "no non-noreply emails harvested yet",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontStyle = FontStyle.Italic,
            fontSize = 12.sp,
        )
        return
    }
    for ((email, logins) in sorted) {
        Text(
            email,
            fontSize = 12.sp,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = 4.dp),
        )
        Sub("from: " + logins.joinToString(", "))
    }
}

@Composable
private fun Badge(text: String) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .padding(horizontal = 8.dp, vertical = 2.dp),
    ) {
        Text(
            text,
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun Sub(text: String) {
    Text(
        text,
        fontSize = 11.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 2.dp),
    )
}

@Composable
private fun EdgeRow(label: String, type: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(horizontal = 8.dp, vertical = 2.dp),
        ) {
            Text(
                type,
                fontSize = 11.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Legend() {
    SectionHeader("Depth legend")
    LegendRow(Color(0xFFF85149), "seed (depth 0)")
    LegendRow(Color(0xFF58A6FF), "depth 1")
    LegendRow(Color(0xFFA371F7), "depth 2")
    LegendRow(Color(0xFF484F58), "orphan / no email")

    SectionHeader("Edge types")
    LegendRow(Color(0xFF56D364), "commit_author")
    LegendRow(Color(0xFF7EE787), "commit_committer")
    LegendRow(Color(0xFF79C0FF), "contributor")
    LegendRow(Color(0xFFA371F7), "collaborator")
    LegendRow(Color(0xFFF0883E), "pr_author")
    LegendRow(Color(0xFFFFA657), "pr_reviewer")
    LegendRow(Color(0xFF6E7681), "follows")
}

@Composable
private fun LegendRow(color: Color, text: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(10.dp))
        Text(
            text,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
