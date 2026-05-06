package com.gitemail

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsPanel(
    params: ScanParams,
    onParamsChange: (ScanParams) -> Unit,
    loading: Boolean,
    error: String?,
    stats: String?,
    onScan: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        Navbar()
        HorizontalDivider(color = MaterialTheme.colorScheme.outline)

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
        ) {
            SectionHeader("Target", topSpacer = false)
            OutlinedTextField(
                value = params.username,
                onValueChange = { onParamsChange(params.copy(username = it)) },
                label = { Text("Username") },
                placeholder = { Text("e.g. defunkt") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(
                value = params.token ?: "",
                onValueChange = {
                    onParamsChange(params.copy(token = it.takeIf { v -> v.isNotEmpty() }))
                },
                label = { Text("GitHub token (optional)") },
                placeholder = { Text("ghp_…") },
                supportingText = {
                    Text(
                        "raises rate limit 60 → 5000 req/hr",
                        fontSize = 11.sp,
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            SectionHeader("Traversal")
            SliderRow("Depth", params.depth, 0..3, discrete = true) {
                onParamsChange(params.copy(depth = it))
            }
            SliderRow("Max users", params.max_users, 1..300) {
                onParamsChange(params.copy(max_users = it))
            }

            SectionHeader("Per-user limits")
            SliderRow("Max repos", params.max_repos, 1..50) {
                onParamsChange(params.copy(max_repos = it))
            }
            SliderRow("Commits per repo", params.max_commits, 1..100) {
                onParamsChange(params.copy(max_commits = it))
            }
            SliderRow("PRs per repo", params.max_prs, 0..50) {
                onParamsChange(params.copy(max_prs = it))
            }
            SliderRow("Followers / following", params.max_followers, 0..200) {
                onParamsChange(params.copy(max_followers = it))
            }

            SectionHeader("Skip")
            CheckRow("followers / following", params.no_followers) {
                onParamsChange(params.copy(no_followers = it))
            }
            CheckRow("collaborators", params.no_collaborators) {
                onParamsChange(params.copy(no_collaborators = it))
            }
            CheckRow("PR participants", params.no_prs) {
                onParamsChange(params.copy(no_prs = it))
            }
            CheckRow("email backfill", params.no_backfill) {
                onParamsChange(params.copy(no_backfill = it))
            }

            SectionHeader("Output")
            CheckRow("include @noreply addresses", params.include_noreply) {
                onParamsChange(params.copy(include_noreply = it))
            }

            Spacer(Modifier.height(20.dp))
            Button(
                onClick = onScan,
                enabled = !loading,
                modifier = Modifier.fillMaxWidth().height(44.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF238636),
                    contentColor = Color.White,
                    disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
                    disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ),
                shape = RoundedCornerShape(6.dp),
                contentPadding = PaddingValues(horizontal = 14.dp),
            ) {
                if (loading) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                        color = Color.White,
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Scanning…", fontWeight = FontWeight.SemiBold)
                } else {
                    Text("Scan graph", fontWeight = FontWeight.SemiBold)
                }
            }

            if (stats != null) {
                Spacer(Modifier.height(14.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(MaterialTheme.colorScheme.surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        stats,
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            if (error != null) {
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(6.dp))
                        .background(Color(0x22F85149))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(error, fontSize = 12.sp, color = Color(0xFFFFA198))
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun Navbar() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface)
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(MaterialTheme.colorScheme.primary),
        )
        Spacer(Modifier.width(10.dp))
        Text(
            "gitemail",
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(Modifier.weight(1f))
        Text(
            "github social graph",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
internal fun SectionHeader(text: String, topSpacer: Boolean = true) {
    if (topSpacer) Spacer(Modifier.height(20.dp))
    Text(
        text.uppercase(),
        fontSize = 11.sp,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun SliderRow(
    label: String,
    value: Int,
    range: IntRange,
    discrete: Boolean = false,
    onChange: (Int) -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(10.dp))
                    .background(Color(0x3358A6FF))
                    .padding(horizontal = 8.dp, vertical = 1.dp),
            ) {
                Text(
                    value.toString(),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Slider(
            value = value.toFloat(),
            onValueChange = { onChange(it.toInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            steps = if (discrete) (range.last - range.first - 1).coerceAtLeast(0) else 0,
            colors = SliderDefaults.colors(
                thumbColor = MaterialTheme.colorScheme.primary,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.outline,
            ),
        )
    }
}

@Composable
private fun CheckRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onChange,
            colors = CheckboxDefaults.colors(
                checkedColor = MaterialTheme.colorScheme.primary,
                uncheckedColor = MaterialTheme.colorScheme.outlineVariant,
                checkmarkColor = MaterialTheme.colorScheme.background,
            ),
        )
        Spacer(Modifier.width(2.dp))
        Text(label, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurface)
    }
}
