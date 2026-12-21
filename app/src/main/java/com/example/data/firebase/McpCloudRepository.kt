package com.example.data.firebase

import android.content.Context
import com.example.R
import com.example.data.db.McpServerEntity
import com.example.data.model.AuthMode
import com.example.data.model.ConnectionStatus
import com.google.firebase.Firebase
import com.google.firebase.auth.auth
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.snapshots
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.tasks.await

private val VALID_DOC_ID_REGEX = Regex("^[a-zA-Z0-9_-]{1,128}$")

class McpCloudRepository(
    context: Context,
    private val userId: String,
) {
    private val db: FirebaseFirestore = FirebaseFirestore.getInstance(
        context.applicationContext.getString(R.string.firestore_database_id)
    )

    private fun serversCollection() =
        db.collection("users").document(userId).collection("servers")

    private fun agentMessagesCollection() =
        db.collection("users").document(userId).collection("agentMessages")

    private fun requireActiveOwner(): String {
        val currentUid = Firebase.auth.currentUser?.uid
        if (currentUid.isNullOrBlank() || currentUid != userId) {
            throw SecurityException("User is not authenticated as owner of this workspace.")
        }
        return currentUid
    }

    private fun sanitizeDocId(rawId: String): String {
        val candidate = rawId.trim().replace(Regex("[^a-zA-Z0-9_-]"), "-").take(128)
        require(VALID_DOC_ID_REGEX.matches(candidate)) { "Invalid Firestore document ID." }
        return candidate
    }

    fun observeServers(): Flow<List<CloudServerProfile>> =
        serversCollection()
            .snapshots()
            .map { snapshot ->
                snapshot.documents.mapNotNull { doc ->
                    doc.toObject(
                        CloudServerProfile::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                }
            }
            .catch { cause ->
                if (cause is CancellationException) throw cause
                if (cause is Exception) {
                    handleFirestoreError(cause, OperationType.LIST, "users/$userId/servers")
                }
                emit(emptyList())
            }

    fun observeAgentMessages(): Flow<List<CloudAgentMessage>> =
        agentMessagesCollection()
            .orderBy("createdAt", Query.Direction.ASCENDING)
            .limit(100)
            .snapshots()
            .map { snapshot ->
                snapshot.documents.mapNotNull { doc ->
                    doc.toObject(
                        CloudAgentMessage::class.java,
                        DocumentSnapshot.ServerTimestampBehavior.ESTIMATE,
                    )
                }
            }
            .catch { cause ->
                if (cause is CancellationException) throw cause
                if (cause is Exception) {
                    handleFirestoreError(cause, OperationType.LIST, "users/$userId/agentMessages")
                }
                emit(emptyList())
            }

    suspend fun upsertServerProfile(server: McpServerEntity): Result<Unit> {
        val path = "users/$userId/servers/${server.id}"
        return try {
            val uid = requireActiveOwner()
            val docId = sanitizeDocId(server.id)
            val cleanUrl = server.url.trim()
            if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://")) {
                return Result.failure(IllegalArgumentException("Server URL must use http:// or https://"))
            }
            val safeName = server.name.trim().ifBlank { "MCP Server" }.take(120)
            val safeAuthMode = AuthMode.fromName(server.authMode).name
            val safeStatus = ConnectionStatus.fromName(server.lastStatus).name
            val safeToolCount = server.toolCount.coerceIn(0, 10_000)
            val docRef = serversCollection().document(docId)

            db.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (snap.exists()) {
                    val updates = mutableMapOf<String, Any?>(
                        "name" to safeName,
                        "url" to cleanUrl.take(512),
                        "authMode" to safeAuthMode,
                        "lastStatus" to safeStatus,
                        "protocolVersion" to server.protocolVersion?.take(64),
                        "serverInfoName" to server.serverInfoName?.take(120),
                        "serverInfoVersion" to server.serverInfoVersion?.take(64),
                        "toolCount" to safeToolCount,
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ).filterValues { it != null }
                    tx.update(docRef, updates)
                } else {
                    val createMap = mutableMapOf<String, Any?>(
                        "userId" to uid,
                        "name" to safeName,
                        "url" to cleanUrl.take(512),
                        "authMode" to safeAuthMode,
                        "lastStatus" to safeStatus,
                        "protocolVersion" to server.protocolVersion?.take(64),
                        "serverInfoName" to server.serverInfoName?.take(120),
                        "serverInfoVersion" to server.serverInfoVersion?.take(64),
                        "toolCount" to safeToolCount,
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ).filterValues { it != null }
                    tx.set(docRef, createMap)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun deleteServerProfile(serverId: String): Result<Unit> {
        val path = "users/$userId/servers/$serverId"
        return try {
            requireActiveOwner()
            val docId = sanitizeDocId(serverId)
            serversCollection().document(docId).delete().await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }

    suspend fun saveAgentMessage(
        id: String,
        role: String,
        text: String,
        model: String? = null,
    ): Result<Unit> {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return Result.success(Unit)
        val safeRole = if (role == "ASSISTANT") "ASSISTANT" else "USER"
        val docId = sanitizeDocId(id)
        val path = "users/$userId/agentMessages/$docId"
        return try {
            val uid = requireActiveOwner()
            val docRef = agentMessagesCollection().document(docId)
            db.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (snap.exists()) {
                    val updates = mutableMapOf<String, Any?>(
                        "text" to cleanText.take(16_000),
                        "model" to model?.take(100),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ).filterValues { it != null }
                    tx.update(docRef, updates)
                } else {
                    val createMap = mutableMapOf<String, Any?>(
                        "userId" to uid,
                        "role" to safeRole,
                        "text" to cleanText.take(16_000),
                        "model" to model?.take(100),
                        "createdAt" to FieldValue.serverTimestamp(),
                        "updatedAt" to FieldValue.serverTimestamp(),
                    ).filterValues { it != null }
                    tx.set(docRef, createMap)
                }
            }.await()
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.WRITE, path)
            Result.failure(e)
        }
    }

    suspend fun clearAgentMessages(): Result<Unit> {
        val path = "users/$userId/agentMessages"
        return try {
            requireActiveOwner()
            val snap = agentMessagesCollection().get().await()
            if (snap.isEmpty) return Result.success(Unit)
            snap.documents.chunked(400).forEach { chunk ->
                val batch = db.batch()
                chunk.forEach { batch.delete(it.reference) }
                batch.commit().await()
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            handleFirestoreError(e, OperationType.DELETE, path)
            Result.failure(e)
        }
    }
}
