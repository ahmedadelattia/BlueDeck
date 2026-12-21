package com.bluedeck.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bluedeck.data.budget.RequestBudget
import com.bluedeck.ui.components.QuietSlider
import com.bluedeck.ui.components.SettingsSection
import com.bluedeck.ui.theme.ErrorRed

/**
 * Settings > Car requests. Shows how many car-waking requests were made today against a budget the owner sets,
 * and the 12V-friendly switch. Cached status reads are never counted.
 */
@Composable
fun CarRequestsSection() {
    val context = LocalContext.current
    LaunchedEffect(Unit) { RequestBudget.load(context) }
    val state by RequestBudget.state.collectAsStateWithLifecycle()
    var draft by remember(state.budget) { mutableFloatStateOf(state.budget.toFloat()) }
    val over = state.level == RequestBudget.Level.EXHAUSTED

    Text(
        when (state.level) {
            RequestBudget.Level.EXHAUSTED -> "Budget used up"
            RequestBudget.Level.LOW -> "Running low"
            RequestBudget.Level.NORMAL -> "${state.remaining} left today"
        },
        style = MaterialTheme.typography.headlineMedium,
        color = if (over) ErrorRed else MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() }
    )
    Text(
        "${state.count} of ${state.budget} requests used today. Resets at midnight.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp)
    )

    SettingsSection(title = "Today") {
        if (state.byKind.isEmpty()) {
            Text(
                "No car-waking requests yet today.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 14.dp)
            )
        } else {
            state.byKind.entries.sortedByDescending { it.value }.forEachIndexed { i, (kind, n) ->
                if (i > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SettingsInfoRow(kind, n.toString())
            }
        }
    }

    SettingsSection(title = "Daily budget") {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Requests per day", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Text(
                draft.toInt().toString(),
                style = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        QuietSlider(
            value = draft,
            onValueChange = { draft = it },
            valueRange = 5f..60f,
            steps = 10,
            description = "Daily request budget, ${draft.toInt()} requests",
            modifier = Modifier.fillMaxWidth()
        )
        LaunchedEffect(draft) {
            if (draft.toInt() != state.budget) {
                kotlinx.coroutines.delay(400)
                RequestBudget.setBudget(context, draft.toInt())
            }
        }
    }

    SettingsSection(title = "") {
        SwitchRow(
            label = "12V-friendly mode",
            hint = "Slows background checks and holds back automatic wake-ups as the budget runs low",
            checked = state.twelveVoltFriendly,
            onChecked = { RequestBudget.setTwelveVoltFriendly(context, it) }
        )
    }

    Text(
        "Reading Hyundai's saved copy of the car's status is free and is not counted. A request counts when it " +
            "makes the car wake up and answer: a live refresh, find my car, a surround capture, or a remote " +
            "command such as lock, unlock, climate or charging. Each wake draws on the small 12V battery, so " +
            "many wakes while parked can drain it. Commands you start always go through; the budget only " +
            "shapes what BlueDeck does on its own.",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 12.dp, bottom = 16.dp)
    )
}
