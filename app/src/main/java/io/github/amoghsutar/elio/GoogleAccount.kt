package io.github.amoghsutar.elio

import android.accounts.Account
import android.app.Activity
import android.content.Intent
import android.content.IntentSender
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks

/** Signing in with Google. The account and password stay with Android; ELIO only receives a short-lived pass for its own Drive files. */
class GoogleAccount(private val activity: Activity) {

    class NeedsSignIn : Exception()

    private val client = Identity.getAuthorizationClient(activity)
    @Volatile private var last: String? = null

    private fun request(email: String?) = AuthorizationRequest.builder().setRequestedScopes(listOf(Scope(DRIVE_FILE)))
        .apply { if (email != null) setAccount(Account(email, "com.google")) }.build()

    /** Asks Google. If it wants to show its own screen, [show] gets it and the answer comes back through [finish]. */
    fun signIn(show: (IntentSender) -> Unit, done: (Result<String>) -> Unit) {
        client.authorize(request(null)).addOnSuccessListener { r ->
            val screen = r.pendingIntent
            if (r.hasResolution() && screen != null) show(screen.intentSender)
            else done(runCatching { r.accessToken!!.also { last = it } })
        }.addOnFailureListener { done(Result.failure(it)) }
    }

    fun finish(data: Intent?): Result<String> = runCatching { client.getAuthorizationResultFromIntent(data).accessToken!!.also { last = it } }

    /** A valid pass, without showing anything. Not on the main thread. */
    fun token(email: String, renew: Boolean): String {
        last?.let { if (!renew) return it }
        if (renew) last?.let { old -> runCatching { GoogleAuthUtil.clearToken(activity.applicationContext, old) } }
        val r = Tasks.await(client.authorize(request(email)))
        if (r.hasResolution()) throw NeedsSignIn()
        return r.accessToken!!.also { last = it }
    }

    fun forget() { last = null }

    companion object {
        const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
        /** Google does not know this app yet: the one-time setup is missing or does not match. */
        fun isSetupMissing(e: Throwable) = e is ApiException && (e.statusCode == 10 || e.statusCode == 8 && "UNREGISTERED" in e.message.orEmpty()) ||
            "UNREGISTERED_ON_API_CONSOLE" in e.toString()
        fun isCancelled(e: Throwable) = e is ApiException && (e.statusCode == 16 || e.statusCode == 12501)
    }
}
