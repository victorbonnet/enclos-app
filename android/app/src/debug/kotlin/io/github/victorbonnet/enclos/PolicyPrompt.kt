package io.github.victorbonnet.enclos

import android.content.Context
import android.content.ContextWrapper
import androidx.activity.ComponentActivity

/** Only the plain, non-exported Compose test activity can host a scoped prompt. No intent or global override. */
internal class PolicyTestContext(activity: ComponentActivity, val prompt: PolicyPrompt) : ContextWrapper(activity) {
    init { require(activity.javaClass == ComponentActivity::class.java) }
}

internal fun Context.policyPrompt() = when (this) {
    is MainActivity -> devicePolicyPrompt()
    is PolicyTestContext -> prompt
    else -> null
}
