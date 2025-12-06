package com.musicplayer.player

import android.net.Uri
import android.util.Log
import androidx.media3.common.C
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.musicplayer.data.remote.SmbClient
import java.io.InputStream

/**
 * ExoPlayer DataSource that streams audio from SMB shares
 */
class SmbDataSource(
    private val smbClient: SmbClient
) : BaseDataSource(/* isNetwork = */ true) {

    private var inputStream: InputStream? = null
    private var uri: Uri? = null
    private var bytesRemaining: Long = 0
    private var opened = false

    companion object {
        private const val TAG = "SmbDataSource"
    }

    @Throws(SmbDataSourceException::class)
    override fun open(dataSpec: DataSpec): Long {
        try {
            uri = dataSpec.uri
            
            // Extract the path from the URI
            // URI format: smb://path/to/file.mp3 or smb:///path/to/file.mp3
            // We need to handle both cases
            val uriString = uri?.toString() ?: throw SmbDataSourceException("Invalid URI")
            val path = when {
                uriString.startsWith("smb:///") -> uriString.removePrefix("smb:///")
                uriString.startsWith("smb://") -> uriString.removePrefix("smb://")
                else -> uri?.path?.trimStart('/') ?: throw SmbDataSourceException("Invalid URI path")
            }

            Log.d(TAG, "Opening SMB stream for path: $path (from URI: $uriString)")

            // Open input stream from SMB
            Log.d(TAG, "Calling smbClient.openInputStream for: $path")
            val result = runCatching {
                // This needs to be called from a coroutine context, but DataSource.open() is synchronous
                // We'll use a blocking approach here
                kotlinx.coroutines.runBlocking {
                    smbClient.openInputStream(path)
                }
            }

            if (result.isFailure) {
                Log.e(TAG, "runBlocking failed: ${result.exceptionOrNull()?.message}")
                throw SmbDataSourceException("Failed to open stream", result.exceptionOrNull())
            }
            
            val streamResult = result.getOrThrow()
            if (streamResult.isFailure) {
                Log.e(TAG, "openInputStream failed: ${streamResult.exceptionOrNull()?.message}")
                throw SmbDataSourceException("SMB open failed: ${streamResult.exceptionOrNull()?.message}", streamResult.exceptionOrNull())
            }

            inputStream = streamResult.getOrThrow()
            Log.d(TAG, "Successfully opened input stream")

            // Get file size if available
            val fileInfoResult = runCatching {
                kotlinx.coroutines.runBlocking {
                    smbClient.getFileInfo(path)
                }
            }

            bytesRemaining = if (fileInfoResult.isSuccess) {
                val fileInfo = fileInfoResult.getOrThrow().getOrThrow()
                fileInfo.size - dataSpec.position
            } else {
                C.LENGTH_UNSET.toLong()
            }

            // Skip to position if needed
            if (dataSpec.position > 0) {
                inputStream?.skip(dataSpec.position)
            }

            opened = true
            transferStarted(dataSpec)

            return if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                bytesRemaining
            } else {
                C.LENGTH_UNSET.toLong()
            }

        } catch (e: Exception) {
            Log.e(TAG, "Failed to open SMB stream", e)
            throw SmbDataSourceException("Failed to open", e)
        }
    }

    @Throws(SmbDataSourceException::class)
    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) {
            return 0
        }

        if (bytesRemaining == 0L) {
            return C.RESULT_END_OF_INPUT
        }

        return try {
            val bytesToRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
                length
            } else {
                minOf(bytesRemaining, length.toLong()).toInt()
            }

            val bytesRead = inputStream?.read(buffer, offset, bytesToRead) ?: C.RESULT_END_OF_INPUT

            if (bytesRead > 0) {
                if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
                    bytesRemaining -= bytesRead
                }
                bytesTransferred(bytesRead)
            }

            bytesRead

        } catch (e: Exception) {
            Log.e(TAG, "Failed to read from SMB stream", e)
            throw SmbDataSourceException("Read failed", e)
        }
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        
        try {
            inputStream?.close()
        } catch (e: Exception) {
            Log.w(TAG, "Error closing input stream", e)
        } finally {
            inputStream = null
            if (opened) {
                opened = false
                transferEnded()
            }
        }
    }

    class Factory(private val smbClient: SmbClient) : DataSource.Factory {
        override fun createDataSource(): DataSource {
            return SmbDataSource(smbClient)
        }
    }
}

class SmbDataSourceException(
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

