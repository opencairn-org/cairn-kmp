package org.opencairn.cairn.android

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.launch
import org.opencairn.cairn.app.CairnApp

class MainActivity : ComponentActivity() {
    private var permissionAnswer: ((Map<String, Boolean>) -> Unit)? = null

    private val permissions =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
            permissionAnswer?.invoke(granted)
            permissionAnswer = null
        }

    private val askForPermissions: (List<String>, (Map<String, Boolean>) -> Unit) -> Unit = { wanted, onResult ->
        permissionAnswer = onResult
        permissions.launch(wanted.toTypedArray())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val app = application as CairnApplication
        app.authFlowFactory.registerActivity(this)
        app.recorderPlatform.permissionRequest = askForPermissions
        setContent { CairnApp(app.graph) }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                app.graph.recorder.screenWanted.collect { on ->
                    if (on) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    } else {
                        window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    }
                }
            }
        }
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
        permissionAnswer?.invoke(emptyMap())
        permissionAnswer = null
        super.onDestroy()
    }
}
