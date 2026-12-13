package com.eterultimate.eteruee.phoneuse

import android.app.AlertDialog
import android.app.KeyguardManager
import android.content.Context
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import androidx.core.view.doOnAttach
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import com.eterultimate.eteruee.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * Consent and the stop control belong to one chat generation. Nothing is restored
 * from a backup, shared with another conversation, or granted by a tool call.
 * All window operations, including claiming the single active slot, are on Main.
 */
internal class PhoneUseTask(
    private val context: Context,
    private val generation: Job,
    private val assistantName: String,
) {
    private companion object {
        var active: PhoneUseTask? = null
        const val CONFIRM_TIMEOUT_MS = 60_000L
    }

    private val main = Handler(Looper.getMainLooper())
    private val windows = context.getSystemService(WindowManager::class.java)
    private var stopButton: Button? = null
    private var visibilityJob: Job? = null
    private var takingScreenshot = false
    private var declined = false

    suspend fun authorize(action: String) = withContext(Dispatchers.Main.immediate) {
        generation.ensureActive()
        check(!declined) { "The user declined this phone task." }
        check(!context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            "The phone is locked. Ask the user to unlock it."
        }
        check(active == null || active === this@PhoneUseTask) { "Another phone task is running." }
        if (stopButton == null) {
            check(ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                "Open EterUee to confirm this task."
            }
            active = this@PhoneUseTask
            try {
                if (withTimeoutOrNull(CONFIRM_TIMEOUT_MS) { confirm() } != true) {
                    declined = true
                    error("The user did not approve this task. Stop.")
                }
                generation.ensureActive()
                showStopButton()
                generation.invokeOnCompletion { main.post { dismiss() } }
            } catch (error: Throwable) {
                dismiss()
                throw error
            }
        }
        val button = checkNotNull(stopButton)
        check(button.isAttachedToWindow) { "The floating stop control is unavailable." }
        takingScreenshot = action == "screenshot"
        button.text = context.getString(R.string.phone_use_stop, action)
    }

    private suspend fun confirm() = suspendCancellableCoroutine { continuation ->
        val owner = assistantName.ifBlank { context.getString(R.string.assistant_page_default_assistant) }
        val dialog = AlertDialog.Builder(context, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle(R.string.phone_use_accessibility_label)
            .setMessage(context.getString(R.string.phone_use_confirm_task, owner))
            .setPositiveButton(R.string.phone_use_allow_task) { _, _ ->
                if (continuation.isActive) continuation.resume(true)
            }
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                if (continuation.isActive) continuation.resume(false)
            }
            .setOnCancelListener { if (continuation.isActive) continuation.resume(false) }
            .create()
        dialog.window?.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        continuation.invokeOnCancellation { main.post { dialog.dismiss() } }
        dialog.show()
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).filterTouchesWhenObscured = true
    }

    private suspend fun showStopButton() {
        val button = Button(context, null, android.R.attr.buttonStyle).apply {
            isAllCaps = false
            // The Activity is in the background while the user-approved task runs.
            keepScreenOn = true
            setOnClickListener {
                declined = true
                generation.cancel(CancellationException("Phone Use stopped by the user"))
                dismiss()
            }
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.END }
        windows.addView(button, params)
        stopButton = button
        // WindowManager registers the view before the first traversal attaches it.
        check(withTimeoutOrNull(2_000L) {
            suspendCancellableCoroutine { ready ->
                button.doOnAttach { if (ready.isActive) ready.resume(true) }
            }
        } == true) { "The floating stop control could not be displayed." }
        visibilityJob = CoroutineScope(Dispatchers.Main.immediate).launch {
            PhoneUseManager.shared.acting.collect { acting ->
                // A gesture must never hide the user's only way to stop a task.
                button.visibility = if (acting && takingScreenshot) View.INVISIBLE else View.VISIBLE
            }
        }
    }

    private fun dismiss() {
        visibilityJob?.cancel()
        visibilityJob = null
        stopButton?.let { button ->
            runCatching { windows.removeViewImmediate(button) }
        }
        stopButton = null
        if (active === this) active = null
    }
}
