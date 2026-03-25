package com.shared.vault.ui

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import androidx.fragment.app.Fragment

fun Activity.startAnimatedActivity(intent: Intent, enterAnim: Int, exitAnim: Int) {
    startActivity(intent, ActivityOptions.makeCustomAnimation(this, enterAnim, exitAnim).toBundle())
}

fun Fragment.startAnimatedActivity(intent: Intent, enterAnim: Int, exitAnim: Int) {
    startActivity(intent, ActivityOptions.makeCustomAnimation(requireContext(), enterAnim, exitAnim).toBundle())
}