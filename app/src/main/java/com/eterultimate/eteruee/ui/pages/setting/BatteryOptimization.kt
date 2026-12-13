package com.eterultimate.eteruee.ui.pages.setting

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.eterultimate.eteruee.R
import com.eterultimate.eteruee.ui.components.ui.CardGroupScope
import me.rerere.hugeicons.HugeIcons
import me.rerere.hugeicons.stroke.ArrowRight01

internal class BatteryOptimizationState(
    val ignoring: Boolean,
    val openSettings: () -> Unit,
)

@Composable
internal fun rememberBatteryOptimizationState(): BatteryOptimizationState {
    val context = LocalContext.current
    fun isIgnoring() = context.getSystemService(PowerManager::class.java)
        ?.isIgnoringBatteryOptimizations(context.packageName) == true

    var ignoring by remember(context) { mutableStateOf(isIgnoring()) }
    LifecycleResumeEffect(context) {
        ignoring = isIgnoring()
        onPauseOrDispose {}
    }
    return BatteryOptimizationState(ignoring) {
        openBatteryOptimizationSettings(context, ignoring)
    }
}

internal fun CardGroupScope.batteryOptimizationItem(state: BatteryOptimizationState) {
    item(
        onClick = state.openSettings,
        headlineContent = { Text(stringResource(R.string.setting_page_preferences_notification_battery_optimization)) },
        supportingContent = {
            val description = if (state.ignoring) {
                R.string.setting_page_preferences_notification_battery_optimization_on
            } else {
                R.string.setting_page_preferences_notification_battery_optimization_off
            }
            Text(stringResource(description))
        },
        trailingContent = { Icon(HugeIcons.ArrowRight01, contentDescription = null) },
    )
}

/** Ask only on an explicit tap. OEMs may not provide all three settings screens. */
@SuppressLint("BatteryLife")
private fun openBatteryOptimizationSettings(context: Context, ignoring: Boolean) {
    val packageUri = "package:${context.packageName}".toUri()
    val intents = buildList {
        if (!ignoring) add(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, packageUri))
        add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri))
    }
    for (intent in intents) {
        try {
            context.startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            continue
        } catch (_: SecurityException) {
            continue
        }
    }
}
