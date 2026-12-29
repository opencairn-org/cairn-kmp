package org.opencairn.cairn.core.data.recording

import cairn.v1.PresignActivityUploadRequest
import cairn.v1.UpdateActivityRequest
import cairn.v1.UploadActivityRequest
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.header
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.opencairn.cairn.core.common.AppError
import org.opencairn.cairn.core.common.logger
import org.opencairn.cairn.core.data.CacheScope
import org.opencairn.cairn.core.domain.model.UploadFailure
import org.opencairn.cairn.core.network.connect.ConnectCode
import org.opencairn.cairn.core.network.connect.ConnectException
import org.opencairn.cairn.core.network.connect.toAppError

/** What an upload attempt came to: the created activities (first leg first) or why not. */
internal sealed interface UploadOutcome {
    class Done(
        val activityIds: List<String>,
    ) : UploadOutcome

    class Failed(
        val failure: UploadFailure,
    ) : UploadOutcome
}

/**
 * Sends one activity file to the active account's server: asks for an upload URL, PUTs the
 * file there and tells the server to import it. A server without object storage has no upload
 * URLs; it gets the file as a form upload instead.
 */
internal class RecordingUploader(
    private val scope: CacheScope,
    private val http: HttpClient,
) {
    @Suppress("TooGenericExceptionCaught")
    suspend fun upload(
        filename: String,
        fit: ByteArray,
    ): UploadOutcome =
        try {
            UploadOutcome.Done(viaUploadUrl(filename, fit) ?: viaForm(filename, fit))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            UploadOutcome.Failed(e.toUploadFailure())
        }

    /**
     * Gives the uploaded activities the user's title. Not worth holding the recording back for:
     * when it fails the activities keep the server's title, which can be changed there.
     */
    @Suppress("TooGenericExceptionCaught")
    suspend fun setTitle(
        activityIds: List<String>,
        title: String,
    ) {
        try {
            val activities = scope.api().activities
            for (id in activityIds) {
                activities.UpdateActivity().execute(
                    UpdateActivityRequest(id = id, field_mask = listOf("title"), title = title),
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            logger("recorder").w(e) { "the title could not be set" }
        }
    }

    /** Null when the server has no object storage to hand out an upload URL for. */
    private suspend fun viaUploadUrl(
        filename: String,
        fit: ByteArray,
    ): List<String>? {
        val activities = scope.api().activities
        val presigned =
            try {
                val request = PresignActivityUploadRequest("fit", FIT_CONTENT_TYPE, fit.size.toLong())
                activities.PresignActivityUpload().execute(request)
            } catch (e: ConnectException) {
                // Reached the server (no transport cause) and it says uploads by URL are off.
                if (e.code == ConnectCode.UNAVAILABLE && e.cause == null) return null
                throw e
            }
        val stored =
            http.put(presigned.upload_url) {
                presigned.required_headers.forEach { (name, value) -> header(name, value) }
                if (presigned.required_headers.keys.none { it.equals(HttpHeaders.ContentType, ignoreCase = true) }) {
                    header(HttpHeaders.ContentType, FIT_CONTENT_TYPE)
                }
                setBody(fit)
            }
        if (!stored.status.isSuccess()) throw AppError.Server("storing the file answered ${stored.status.value}")
        val response = activities.UploadActivity().execute(UploadActivityRequest(presigned.blob_id, filename))
        return response.activity_ids.ifEmpty { listOf(response.activity_id) }
    }

    private suspend fun viaForm(
        filename: String,
        fit: ByteArray,
    ): List<String> {
        val response =
            http.submitFormWithBinaryData(
                url = scope.serverBaseUrl().trimEnd('/') + "/api/activities/upload",
                formData =
                    formData {
                        append(
                            "file",
                            fit,
                            Headers.build {
                                append(HttpHeaders.ContentType, FIT_CONTENT_TYPE)
                                append(HttpHeaders.ContentDisposition, "filename=\"$filename\"")
                            },
                        )
                    },
            ) {
                scope.authHeaders().forEach { (name, value) -> header(name, value) }
            }
        if (!response.status.isSuccess()) throw response.toError()
        val body = json.parseToJsonElement(response.bodyAsText()).jsonObject
        val all = body["activity_ids"]?.jsonArray?.map { it.jsonPrimitive.content }.orEmpty()
        val first = body["activity_id"]?.jsonPrimitive?.content
        return all.ifEmpty { listOfNotNull(first) }.ifEmpty { throw AppError.Server("the server named no activity") }
    }

    /** The form upload answers with plain HTTP statuses; a reached quota is a 403 that says so. */
    private suspend fun HttpResponse.toError(): Exception {
        val text = bodyAsText().take(MAX_ERROR_CHARS)
        return when (status) {
            HttpStatusCode.Unauthorized -> {
                AppError.Unauthenticated()
            }

            HttpStatusCode.Forbidden -> {
                if ("quota" in text) Refused(UploadFailure.QUOTA) else AppError.PermissionDenied(text)
            }

            HttpStatusCode.BadGateway, HttpStatusCode.ServiceUnavailable, HttpStatusCode.GatewayTimeout -> {
                AppError.Unavailable()
            }

            else -> {
                AppError.Server("the upload answered ${status.value}: $text")
            }
        }
    }

    private class Refused(
        val failure: UploadFailure,
    ) : Exception(failure.name)

    private fun Throwable.toUploadFailure(): UploadFailure =
        (this as? Refused)?.failure ?: (this as? ConnectException)?.refusal() ?: when (val error = toAppError()) {
            is AppError.Network, is AppError.Unavailable -> {
                UploadFailure.OFFLINE
            }

            is AppError.PermissionDenied, is AppError.Unauthenticated -> {
                UploadFailure.NOT_ALLOWED
            }

            // Anything that is not an answer from the server is a connection that did not work.
            is AppError.Unknown -> {
                if (error.cause is ConnectException) UploadFailure.REJECTED else UploadFailure.OFFLINE
            }

            else -> {
                UploadFailure.REJECTED
            }
        }

    /** What the server's own refusals mean; null for everything the general mapping covers. */
    private fun ConnectException.refusal(): UploadFailure? =
        when (code) {
            ConnectCode.RESOURCE_EXHAUSTED -> UploadFailure.QUOTA
            ConnectCode.PERMISSION_DENIED, ConnectCode.UNAUTHENTICATED -> UploadFailure.NOT_ALLOWED
            else -> null
        }

    private companion object {
        const val FIT_CONTENT_TYPE = "application/vnd.ant.fit"
        const val MAX_ERROR_CHARS = 200
        val json = Json { ignoreUnknownKeys = true }
    }
}
