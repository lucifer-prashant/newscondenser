package com.condense.data

import com.condense.api.Backend
import com.google.firebase.Timestamp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.tasks.await

class Repo {
    private val auth get() = FirebaseAuth.getInstance()
    private val db get() = FirebaseFirestore.getInstance()

    private fun uid(): String =
        auth.currentUser?.uid ?: error("Not signed in")

    private fun docToEntry(d: com.google.firebase.firestore.DocumentSnapshot) = Entry(
        id = d.id,
        urlHash = d.getString("urlHash").orEmpty(),
        url = d.getString("url").orEmpty(),
        title = d.getString("title").orEmpty(),
        favicon = d.getString("favicon").orEmpty(),
        domain = d.getString("domain").orEmpty(),
        nuke = d.getString("nuke").orEmpty(),
        tldr = d.getString("tldr").orEmpty(),
        brief = d.getString("brief").orEmpty(),
        tags = (d.get("tags") as? List<*>)?.filterIsInstance<String>().orEmpty(),
        pinned = d.getBoolean("pinned") ?: false,
        originalChars = (d.getLong("originalChars") ?: 0L).toInt(),
        originalWords = (d.getLong("originalWords") ?: 0L).toInt(),
        condenseMs = (d.getLong("condenseMs") ?: 0L).toInt(),
        createdAt = d.getTimestamp("createdAt"),
    )

    suspend fun condenseAndStore(url: String, forceRefresh: Boolean = false): Pair<String, CondenseResult> {
        val cr = Backend.condense(url, forceRefresh = forceRefresh)

        val ref = db.collection("users").document(uid())
            .collection("entries").document(cr.urlHash)
        ref.set(
            mapOf(
                "urlHash" to cr.urlHash,
                "url" to cr.url,
                "title" to cr.title,
                "favicon" to cr.favicon,
                "domain" to java.net.URI(cr.url).host.orEmpty(),
                "nuke" to cr.nuke,
                "tldr" to cr.tldr,
                "brief" to cr.brief,
                "tags" to cr.tags,
                "originalChars" to cr.originalChars.toLong(),
                "originalWords" to cr.originalWords.toLong(),
                "condenseMs" to cr.condenseMs.toLong(),
                "createdAt" to FieldValue.serverTimestamp(),
            ),
            com.google.firebase.firestore.SetOptions.mergeFields(
                "urlHash","url","title","favicon","domain","nuke","tldr","brief","tags",
                "originalChars","originalWords","condenseMs","createdAt"
            )
        ).await()
        return cr.urlHash to cr
    }

    fun entries(): Flow<List<Entry>> = callbackFlow {
        val reg = db.collection("users").document(uid())
            .collection("entries")
            .orderBy("createdAt", Query.Direction.DESCENDING)
            .addSnapshotListener { snap, err ->
                if (err != null) { close(err); return@addSnapshotListener }
                val list = snap?.documents?.map(::docToEntry).orEmpty()
                trySend(list)
            }
        awaitClose { reg.remove() }
    }

    suspend fun entry(id: String): Entry? {
        val d = db.collection("users").document(uid())
            .collection("entries").document(id).get().await()
        if (!d.exists()) return null
        return docToEntry(d)
    }

    suspend fun delete(id: String) {
        db.collection("users").document(uid())
            .collection("entries").document(id).delete().await()
    }

    suspend fun togglePin(id: String, pinned: Boolean) {
        db.collection("users").document(uid())
            .collection("entries").document(id)
            .update("pinned", pinned).await()
    }

    suspend fun deleteAll() {
        val snap = db.collection("users").document(uid())
            .collection("entries").get().await()
        val batch = db.batch()
        snap.documents.forEach { batch.delete(it.reference) }
        batch.commit().await()
    }
}
