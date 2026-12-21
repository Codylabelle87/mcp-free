package com.example.data.firebase

import androidx.annotation.Keep
import com.example.data.model.AuthMode
import com.example.data.model.ConnectionStatus
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.IgnoreExtraProperties
import com.google.firebase.firestore.ServerTimestamp

@Keep
@IgnoreExtraProperties
data class CloudServerProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val name: String = "",
    val url: String = "",
    val authMode: String = AuthMode.OAUTH_PKCE.name,
    val lastStatus: String = ConnectionStatus.DISCONNECTED.name,
    val protocolVersion: String? = null,
    val serverInfoName: String? = null,
    val serverInfoVersion: String? = null,
    val toolCount: Int = 0,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
) {
    fun resolvedAuthMode(): AuthMode = AuthMode.fromName(authMode)
    fun resolvedStatus(): ConnectionStatus = ConnectionStatus.fromName(lastStatus)
}

@Keep
@IgnoreExtraProperties
data class CloudAgentMessage(
    @DocumentId val id: String = "",
    val userId: String = "",
    val role: String = "USER",
    val text: String = "",
    val model: String? = null,
    @ServerTimestamp val createdAt: Timestamp? = null,
    @ServerTimestamp val updatedAt: Timestamp? = null,
)
