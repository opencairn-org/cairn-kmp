package org.opencairn.cairn.android

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.coroutines.launch
import org.opencairn.cairn.app.CairnApp

class MainActivity : ComponentActivity() {
    private var permissionAnswer: ((Boolean) -> Unit)? = null

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            permissionAnswer?.invoke(granted[Manifest.permission.ACCESS_FINE_LOCATION] == true)
            permissionAnswer = null
        }

    /** Asks for the position and, with it, for showing the notification of a running recording. */
    private val askForPermissions: ((Boolean) -> Unit) -> Unit = { onResult ->
        permissionAnswer = onResult
        val wanted =
            buildList {
                // Android grants the exact position only when the rough one is asked for with it.
                add(Manifest.permission.ACCESS_FINE_LOCATION)
                add(Manifest.permission.ACCESS_COARSE_LOCATION)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
            }
        permissions.launch(wanted.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as CairnApplication
        app.authFlowFactory.registerActivity(this)
        app.recorderPlatform.permissionRequest = askForPermissions
        setContent { CairnApp(app.graph) }
    }

    override fun onStart() {
        super.onStart()
        // Opening the app is a good moment to send what could not be sent before.
        val app = application as CairnApplication
        app.scope.launch { app.graph.recorder.uploadPending() }
    }

    override fun onDestroy() {
        val app = application as CairnApplication
        if (app.recorderPlatform.permissionRequest === askForPermissions) app.recorderPlatform.permissionRequest = null
        permissionAnswer?.invoke(false)
        permissionAnswer = null
        super.onDestroy()
    }
}
