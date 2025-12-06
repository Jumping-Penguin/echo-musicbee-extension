package com.musicplayer.player

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener

/**
 * A hybrid DataSource that routes requests to appropriate data sources based on URI scheme:
 * - smb:// -> SmbDataSource (for network streaming)
 * - file://, content://, etc. -> DefaultDataSource (for local files)
 */
class HybridDataSource(
    private val smbDataSourceFactory: DataSource.Factory,
    private val defaultDataSourceFactory: DataSource.Factory
) : DataSource {

    private var activeDataSource: DataSource? = null
    private var currentUri: Uri? = null

    override fun addTransferListener(transferListener: TransferListener) {
        // Transfer listeners are handled by the underlying data sources
    }

    override fun open(dataSpec: DataSpec): Long {
        currentUri = dataSpec.uri
        
        // Choose the appropriate data source based on URI scheme
        activeDataSource = when (dataSpec.uri.scheme?.lowercase()) {
            "smb" -> smbDataSourceFactory.createDataSource()
            else -> defaultDataSourceFactory.createDataSource()
        }
        
        return activeDataSource?.open(dataSpec) ?: C.LENGTH_UNSET.toLong()
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        return activeDataSource?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT
    }

    override fun getUri(): Uri? {
        return activeDataSource?.uri ?: currentUri
    }

    override fun close() {
        activeDataSource?.close()
        activeDataSource = null
        currentUri = null
    }
}

