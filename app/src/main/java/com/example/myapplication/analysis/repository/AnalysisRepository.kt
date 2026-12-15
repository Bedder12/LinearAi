package com.example.myapplication.analysis.repository

import com.example.myapplication.analysis.network.AnalysisApi
import com.example.myapplication.analysis.transport.AnalysisRequestPayload
import com.example.myapplication.analysis.transport.toAnalysisRequestPayload
import com.example.myapplication.domain.StudentWork
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import retrofit2.HttpException

@Serializable
private data class ProblemDetails(
    val type: String,
    val acceptedRevision: Long? = null
)

/**
 * Error details are opt-in so JVM tests and release callers do not accidentally log
 * handwriting, session IDs, or network request bodies.
 */
class AnalysisRepository(
    private val api: AnalysisApi,
    private val transportDiagnostic: (String) -> Unit = {}
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun analyze(studentWork: StudentWork): SyncResult {
        return analyze(studentWork.toAnalysisRequestPayload())
    }

    suspend fun analyze(request: AnalysisRequestPayload): SyncResult {
        return try {
            transportDiagnostic("attempting revision ${request.revision}")
            val response = api.check(request)
            if (response.status == "accepted" &&
                response.acceptedRevision >= request.revision
            ) {
                // A newer server revision does not authorize acknowledging newer local edits.
                transportDiagnostic("accepted revision ${request.revision}")
                SyncResult.Success(request.revision)
            } else {
                SyncResult.UnexpectedFailure
            }
        } catch (exception: CancellationException) {
            throw exception
        } catch (exception: HttpException) {
            transportDiagnostic("HTTP response ${exception.code()} for revision ${request.revision}")
            mapHttpError(exception)
        } catch (exception: IOException) {
            // Only a debug-only caller provides a logger. No body or session identifier.
            transportDiagnostic(
                "revision ${request.revision} transport ${exception.javaClass.simpleName}: " +
                    exception.message.orEmpty()
            )
            SyncResult.TemporaryFailure
        } catch (exception: Exception) {
            transportDiagnostic(
                "revision ${request.revision} unexpected ${exception.javaClass.simpleName}"
            )
            SyncResult.UnexpectedFailure
        }
    }

    private fun mapHttpError(exception: HttpException): SyncResult {
        val status = exception.code()
        val problem = try {
            exception.response()?.errorBody()?.string()?.let {
                json.decodeFromString<ProblemDetails>(it)
            }
        } catch (_: Exception) {
            null
        }

        return when {
            status == 409 &&
                problem?.type == "/problems/revision-gap" &&
                problem.acceptedRevision != null &&
                problem.acceptedRevision >= 0 ->
                SyncResult.RevisionGap(problem.acceptedRevision)

            status == 409 && problem?.type == "/problems/revision-conflict" ->
                SyncResult.RevisionConflict

            status == 422 -> SyncResult.InvalidRequest
            status == 429 || status in 500..599 -> SyncResult.TemporaryFailure
            else -> SyncResult.UnexpectedFailure
        }
    }
}
