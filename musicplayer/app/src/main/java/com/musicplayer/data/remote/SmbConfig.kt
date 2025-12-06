package com.musicplayer.data.remote

data class SmbConfig(
    val serverAddress: String,
    val shareName: String,
    val username: String,
    val password: String,
    val domain: String = ""
) {
    fun toSmbUrl(): String {
        return "smb://$serverAddress/$shareName/"
    }

    fun isValid(): Boolean {
        return serverAddress.isNotBlank() && shareName.isNotBlank()
    }
}

