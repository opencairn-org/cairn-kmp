package org.opencairn.cairn.app.screenshots

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.opencairn.cairn.core.domain.model.AccountKey
import org.opencairn.cairn.core.domain.model.DeviceSignIn
import org.opencairn.cairn.core.domain.model.Preferences
import org.opencairn.cairn.core.domain.model.Server
import org.opencairn.cairn.core.domain.model.User
import org.opencairn.cairn.core.domain.repository.SessionRepository

/** Signed in as the sample user on a server that knows multisport. */
class SampleSession : SessionRepository {
    override val activeAccount: Flow<AccountKey?> = flowOf(null)
    override val currentUser: Flow<User?> = flowOf(sampleUser)

    override suspend fun discoverServer(baseUrl: String): Result<Server> = error("unused")

    override suspend fun signIn(server: Server): Result<User> = Result.success(sampleUser)

    override suspend fun signInWithToken(
        server: Server,
        token: String,
    ): Result<User> = error("unused")

    override suspend fun startDeviceSignIn(server: Server): Result<DeviceSignIn> = error("unused")

    override suspend fun completeDeviceSignIn(
        server: Server,
        signIn: DeviceSignIn,
    ): Result<User> = error("unused")

    override suspend fun refreshCurrentUser(): Result<User> = Result.success(sampleUser)

    override suspend fun updatePreferences(preferences: Preferences): Result<User> = Result.success(sampleUser)

    override suspend fun activeServer() =
        Server("https://cairn.example", "0.8.0", federationEnabled = false, oauthEnabled = true)

    override suspend fun signOut() = Unit
}
