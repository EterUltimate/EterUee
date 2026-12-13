package com.eterultimate.eteruee.ui.components.ui

import android.view.Window
import android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import com.eterultimate.eteruee.utils.getActivity
import java.util.WeakHashMap

// Generation and dictation have separate lifecycles, but share the same window flag.
private class ScreenOnRequest(var count: Int, val alreadyOn: Boolean)
private val requests = WeakHashMap<Window, ScreenOnRequest>()

@Composable
fun KeepScreenOn() {
    val window = LocalContext.current.getActivity()?.window ?: return
    DisposableEffect(window) {
        val request = requests.getOrPut(window) {
            ScreenOnRequest(0, window.attributes.flags and FLAG_KEEP_SCREEN_ON != 0)
        }
        if (request.count++ == 0 && !request.alreadyOn) window.addFlags(FLAG_KEEP_SCREEN_ON)
        onDispose {
            if (--request.count == 0) {
                requests.remove(window)
                if (!request.alreadyOn) window.clearFlags(FLAG_KEEP_SCREEN_ON)
            }
        }
    }
}

