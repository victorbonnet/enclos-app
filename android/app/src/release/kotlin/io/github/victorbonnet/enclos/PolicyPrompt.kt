package io.github.victorbonnet.enclos

import android.content.Context

internal fun Context.policyPrompt() = (this as? MainActivity)?.devicePolicyPrompt()
