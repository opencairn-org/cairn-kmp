package org.opencairn.cairn.android

import android.app.Application
import dev.zacsweers.metro.createGraphFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.opencairn.cairn.BuildConfig
import org.opencairn.cairn.app.di.AppGraph
import org.opencairn.cairn.app.di.PlatformContext
import org.opencairn.cairn.core.auth.AndroidSecretStore
import org.opencairn.cairn.core.auth.AuthFlow
import org.opencairn.cairn.core.auth.AuthPlatform
import org.opencairn.cairn.core.auth.OidcLibraryAuthFlow
import org.opencairn.cairn.core.auth.SecretStore
import org.opencairn.cairn.core.database.DatabaseDriverFactory
import org.opencairn.cairn.core.domain.repository.RecorderPlatform
import org.publicvalue.multiplatform.oidc.appsupport.AndroidCodeAuthFlowFactory

class CairnApplication : Application() {
    /** One factory per process; activities register with it in onCreate (see MainActivity). */
    val authFlowFactory = AndroidCodeAuthFlowFactory(useWebView = false)

    /** Work that outlives every screen: the recording and its upload. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    lateinit var recorderPlatform: AndroidRecorderPlatform
        private set

    lateinit var graph: AppGraph
        private set

    override fun onCreate() {
        super.onCreate()
        recorderPlatform = AndroidRecorderPlatform(this)
        graph = createGraphFactory<AppGraph.Factory>().create(AndroidPlatformContext(this))
        // A recording the app was ended in goes on; one that is waiting for the server is sent.
        scope.launch {
            graph.recorder.restore()
            graph.recorder.uploadPending()
        }
    }
}

class AndroidPlatformContext(
    private val app: CairnApplication,
) : PlatformContext {
    override val appVersion: String = BuildConfig.VERSION_NAME

    // Release builds from the GitHub release page have no store to update them; debug builds carry a
    // development version that every release would look newer than.
    override val updateNotice: Boolean = BuildConfig.DISTRIBUTION == "github" && !BuildConfig.DEBUG
    override val databaseDriverFactory = DatabaseDriverFactory(app)
    override val recorderPlatform: RecorderPlatform = app.recorderPlatform
    override val authPlatform: AuthPlatform =
        object : AuthPlatform {
            override val redirectUri: String = "org.opencairn.cairn:/oauth/callback"
            override val authFlow: AuthFlow = OidcLibraryAuthFlow(app.authFlowFactory)
            override val secretStore: SecretStore = AndroidSecretStore(app)
        }
}
