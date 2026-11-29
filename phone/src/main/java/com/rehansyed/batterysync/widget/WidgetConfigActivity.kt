package com.rehansyed.batterysync.widget

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.rehansyed.batterysync.R
import com.rehansyed.batterysync.shared.EarbudsMode
import com.rehansyed.batterysync.ui.theme.BatterySyncTheme

/**
 * The widget's settings screen (`android:configure` in each provider XML): one setting, how earbuds are
 * drawn, and Done. The launcher opens it when a widget is placed (before Android 12) and from the widget's
 * long-press menu ("reconfigurable"); with `configuration_optional` placing works without it.
 *
 * Dismissing the screen still returns RESULT_OK, so a widget is never lost for not choosing; the widget is
 * redrawn whenever the screen closes, which is also the first draw on launchers that wait for it.
 */
class WidgetConfigActivity : ComponentActivity() {
    private var appWidgetId = AppWidgetManager.INVALID_APPWIDGET_ID
    private var valid = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        appWidgetId = intent?.extras?.getInt(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
            ?: AppWidgetManager.INVALID_APPWIDGET_ID
        // Only a widget of ours that exists: anything else (a stray intent) closes at once.
        valid = appWidgetId != AppWidgetManager.INVALID_APPWIDGET_ID &&
            AppWidgetManager.getInstance(this).getAppWidgetInfo(appWidgetId)?.provider?.packageName == packageName
        if (!valid) {
            setResult(RESULT_CANCELED)
            finish()
            return
        }
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, appWidgetId))
        val config = WidgetConfig.of(this)
        setContent {
            BatterySyncTheme {
                WidgetConfigScreen(initial = config.earbudsMode(appWidgetId)) { mode ->
                    config.setEarbudsMode(appWidgetId, mode)
                    finish()
                }
            }
        }
    }

    override fun finish() {
        if (valid) WidgetUpdater.updateFromSystem(this, null)
        super.finish()
    }
}

@Composable
private fun WidgetConfigScreen(initial: EarbudsMode, onDone: (EarbudsMode) -> Unit) {
    var mode by rememberSaveable { mutableStateOf(initial) }
    Column(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface).safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Text(stringResource(R.string.widget_config_title), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.widget_config_earbuds), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(8.dp))
        Column(Modifier.selectableGroup()) {
            Option(EarbudsMode.COMBINED, mode, R.string.widget_config_combined, R.string.widget_config_combined_help) { mode = it }
            Option(EarbudsMode.SPLIT, mode, R.string.widget_config_split, R.string.widget_config_split_help) { mode = it }
        }
        Spacer(Modifier.weight(1f))
        Button(onClick = { onDone(mode) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.widget_config_done)) }
    }
}

@Composable
private fun Option(value: EarbudsMode, selected: EarbudsMode, title: Int, help: Int, onSelect: (EarbudsMode) -> Unit) {
    Row(
        Modifier.fillMaxWidth().selectable(selected = value == selected, role = Role.RadioButton, onClick = { onSelect(value) }).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected = value == selected, onClick = null)
        Column {
            Text(stringResource(title), style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
            Text(stringResource(help), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
