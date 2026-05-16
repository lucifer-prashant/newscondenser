package com.condense

import android.app.Application
import com.condense.data.CondenseResult
import com.condense.data.Repo
import com.condense.notify.Notify
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import java.util.concurrent.ConcurrentHashMap

class CondenseApp : Application() {
    val repo by lazy { Repo() }

    /** App-scoped coroutine scope. Survives Activity lifecycle. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Active condense jobs keyed by URL — lets ShareActivity reattach if recreated. */
    private val inflight = ConcurrentHashMap<String, Deferred<Pair<String, CondenseResult>>>()

    /**
     * Kick off a condense in the app scope so it survives if the user dismisses the share sheet.
     * Fires a notification on success. Returns the Deferred so the UI can await + display.
     */
    fun startCondense(url: String): Deferred<Pair<String, CondenseResult>> {
        inflight[url]?.let { if (!it.isCancelled) return it }
        val deferred = scope.async {
            val result = repo.condenseAndStore(url)
            val (entryId, cr) = result
            Notify.postCondenseDone(this@CondenseApp, entryId, cr.title, cr.nuke.ifBlank { cr.tldr })
            result
        }
        inflight[url] = deferred
        deferred.invokeOnCompletion { inflight.remove(url) }
        return deferred
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    companion object {
        lateinit var instance: CondenseApp
            private set
    }
}
