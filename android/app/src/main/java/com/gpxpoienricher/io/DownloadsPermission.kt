package com.gpxpoienricher.io

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import com.google.android.material.snackbar.Snackbar
import com.gpxpoienricher.R

/** Requests the legacy permission for writing to public Downloads on API 26–28. */
internal class DownloadsPermission(private val fragment: Fragment) {
    private val permission = Manifest.permission.WRITE_EXTERNAL_STORAGE
    private var pendingAction: (() -> Unit)? = null

    private val launcher = fragment.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { granted ->
        val action = pendingAction
        pendingAction = null
        if (granted) {
            action?.invoke()
        } else {
            fragment.view?.let {
                Snackbar.make(it, R.string.msg_storage_permission_denied, Snackbar.LENGTH_LONG).show()
            }
        }
    }

    fun run(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(fragment.requireContext(), permission) ==
                PackageManager.PERMISSION_GRANTED
        ) {
            action()
            return
        }

        if (fragment.shouldShowRequestPermissionRationale(permission)) {
            Snackbar.make(
                fragment.requireView(), R.string.msg_storage_permission_for_downloads, Snackbar.LENGTH_LONG,
            ).setAction(android.R.string.ok) { request(action) }.show()
        } else {
            request(action)
        }
    }

    private fun request(action: () -> Unit) {
        pendingAction = action
        launcher.launch(permission)
    }
}
