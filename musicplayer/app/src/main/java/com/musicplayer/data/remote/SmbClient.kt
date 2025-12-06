package com.musicplayer.data.remote

import android.util.Log
import jcifs.CIFSContext
import jcifs.config.PropertyConfiguration
import jcifs.context.BaseContext
import jcifs.smb.NtlmPasswordAuthenticator
import jcifs.smb.SmbFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.InputStream
import java.util.Properties
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SmbClient @Inject constructor() {

    private var context: CIFSContext? = null
    private var currentConfig: SmbConfig? = null

    private companion object {
        const val TAG = "SmbClient"
    }

    suspend fun connect(config: SmbConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            Log.d(TAG, "Attempting to connect to ${config.serverAddress}")

            val properties = Properties().apply {
                setProperty("jcifs.smb.client.minVersion", "SMB202")
                setProperty("jcifs.smb.client.maxVersion", "SMB311")
                setProperty("jcifs.smb.client.dfs.disabled", "true")
                setProperty("jcifs.smb.client.responseTimeout", "15000")
                setProperty("jcifs.smb.client.connTimeout", "10000")
                // Network settings for direct IP connections
                setProperty("jcifs.netbios.hostname", "ANDROID")
                setProperty("jcifs.resolveOrder", "DNS")
                setProperty("jcifs.smb.client.useExtendedSecurity", "true")
            }

            val propertyConfig = PropertyConfiguration(properties)
            val baseContext = BaseContext(propertyConfig)

            val auth = NtlmPasswordAuthenticator(
                config.domain.ifBlank { null },
                config.username,
                config.password
            )

            context = baseContext.withCredentials(auth)
            currentConfig = config

            // Test connection
            val testUrl = config.toSmbUrl()
            val testFile = SmbFile(testUrl, context)
            testFile.exists() // This will throw if connection fails

            Log.d(TAG, "Successfully connected to ${config.serverAddress}")
            Result.success(true)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to connect: ${e.message}", e)
            context = null
            currentConfig = null
            Result.failure(e)
        }
    }

    suspend fun testConnection(config: SmbConfig): Result<Boolean> = withContext(Dispatchers.IO) {
        try {
            val properties = Properties().apply {
                setProperty("jcifs.smb.client.minVersion", "SMB202")
                setProperty("jcifs.smb.client.maxVersion", "SMB311")
                setProperty("jcifs.smb.client.dfs.disabled", "true")
                setProperty("jcifs.smb.client.responseTimeout", "10000")
                setProperty("jcifs.smb.client.connTimeout", "5000")
                // Network settings for direct IP connections
                setProperty("jcifs.netbios.hostname", "ANDROID")
                setProperty("jcifs.resolveOrder", "DNS")
                setProperty("jcifs.smb.client.useExtendedSecurity", "true")
            }

            val propertyConfig = PropertyConfiguration(properties)
            val baseContext = BaseContext(propertyConfig)

            val auth = NtlmPasswordAuthenticator(
                config.domain.ifBlank { null },
                config.username,
                config.password
            )

            val testContext = baseContext.withCredentials(auth)
            
            // Test connection to server root to list shares
            val testUrl = "smb://${config.serverAddress}/"
            Log.d(TAG, "Testing connection to: $testUrl")
            val testFile = SmbFile(testUrl, testContext)
            
            val exists = testFile.exists()
            Log.d(TAG, "Connection test result: $exists")
            Result.success(exists)
        } catch (e: Exception) {
            Log.e(TAG, "Connection test failed: ${e.message}", e)
            Result.failure(e)
        }
    }
    
    suspend fun listShares(serverAddress: String, username: String, password: String, domain: String = ""): Result<List<String>> = withContext(Dispatchers.IO) {
        try {
            val properties = Properties().apply {
                setProperty("jcifs.smb.client.minVersion", "SMB202")
                setProperty("jcifs.smb.client.maxVersion", "SMB311")
                setProperty("jcifs.smb.client.dfs.disabled", "true")
                setProperty("jcifs.smb.client.responseTimeout", "10000")
                setProperty("jcifs.smb.client.connTimeout", "5000")
                // Network settings for direct IP connections
                setProperty("jcifs.netbios.hostname", "ANDROID")
                setProperty("jcifs.resolveOrder", "DNS")
                setProperty("jcifs.smb.client.useExtendedSecurity", "true")
            }

            val propertyConfig = PropertyConfiguration(properties)
            val baseContext = BaseContext(propertyConfig)

            val auth = NtlmPasswordAuthenticator(
                domain.ifBlank { null },
                username,
                password
            )

            val testContext = baseContext.withCredentials(auth)
            
            // For direct IP addresses, use a fallback approach
            val isDirectIp = serverAddress.matches(Regex("\\d+\\.\\d+\\.\\d+\\.\\d+"))
            
            if (isDirectIp) {
                Log.d(TAG, "Direct IP detected: $serverAddress")
                // Try to list shares, but if it fails, return common share names
                try {
                    val serverUrl = "smb://$serverAddress/"
                    Log.d(TAG, "Attempting to list shares from: $serverUrl")
                    val serverFile = SmbFile(serverUrl, testContext)
                    
                    val shares = serverFile.listFiles()?.mapNotNull { file ->
                        try {
                            val name = file.name.trim().trimEnd('/')
                            if (name.isNotEmpty() && !name.startsWith(".") && !name.endsWith("$")) {
                                name
                            } else {
                                null
                            }
                        } catch (e: Exception) {
                            Log.w(TAG, "Error reading share: ${e.message}")
                            null
                        }
                    } ?: emptyList()
                    
                    if (shares.isNotEmpty()) {
                        Log.d(TAG, "Found ${shares.size} shares: $shares")
                        return@withContext Result.success(shares)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to enumerate shares directly: ${e.message}")
                }
                
                // Fallback: return common share names for direct IP
                Log.d(TAG, "Using common share names as fallback")
                return@withContext Result.success(listOf(
                    "Music", "Public", "Users", "Share", "Media", "Documents", "Downloads"
                ))
            } else {
                // Hostname - use normal enumeration
                val serverUrl = "smb://$serverAddress/"
                Log.d(TAG, "Listing shares on: $serverUrl")
                val serverFile = SmbFile(serverUrl, testContext)
                
                val shares = serverFile.listFiles()?.mapNotNull { file ->
                    try {
                        val name = file.name.trim().trimEnd('/')
                        if (name.isNotEmpty() && !name.startsWith(".") && !name.endsWith("$")) {
                            name
                        } else {
                            null
                        }
                    } catch (e: Exception) {
                        Log.w(TAG, "Error reading share: ${e.message}")
                        null
                    }
                } ?: emptyList()

                Log.d(TAG, "Found ${shares.size} shares: $shares")
                Result.success(shares)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to list shares: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun listDirectory(path: String = ""): Result<List<SmbFileInfo>> = withContext(Dispatchers.IO) {
        try {
            val ctx = context ?: return@withContext Result.failure(
                IllegalStateException("Not connected. Call connect() first.")
            )
            val config = currentConfig ?: return@withContext Result.failure(
                IllegalStateException("No configuration available.")
            )

            val fullPath = if (path.isEmpty()) {
                config.toSmbUrl()
            } else {
                config.toSmbUrl() + path.trimStart('/')
            }

            Log.d(TAG, "Listing directory: $fullPath")
            Log.d(TAG, "Using credentials: ${config.username}@${config.domain}")

            val smbDir = SmbFile(fullPath, ctx)
            
            Log.d(TAG, "Checking if directory exists...")
            if (!smbDir.exists()) {
                return@withContext Result.failure(
                    IllegalArgumentException("Directory does not exist: $fullPath")
                )
            }
            
            Log.d(TAG, "Checking if path is directory...")
            if (!smbDir.isDirectory) {
                return@withContext Result.failure(
                    IllegalArgumentException("Path is not a directory: $fullPath")
                )
            }
            
            Log.d(TAG, "Checking permissions - canRead: ${smbDir.canRead()}, canWrite: ${smbDir.canWrite()}")
            if (!smbDir.canRead()) {
                return@withContext Result.failure(
                    SecurityException("No read permission for: $fullPath. User '${config.username}' needs READ permission on this share.")
                )
            }

            Log.d(TAG, "Attempting to list files...")
            val files = smbDir.listFiles()?.mapNotNull { file ->
                try {
                    val fileName = file.name.trim().trimEnd('/')
                    if (fileName.isEmpty() || fileName.startsWith(".")) {
                        null  // Skip hidden files and empty names
                    } else {
                        SmbFileInfo(
                            name = fileName,
                            path = file.path.removePrefix(config.toSmbUrl()),
                            isDirectory = file.isDirectory,
                            size = if (file.isDirectory) 0 else file.length(),
                            lastModified = file.lastModified(),
                            extension = if (file.isDirectory) "" else fileName.substringAfterLast('.', "")
                        )
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Error reading file info for ${file.name}: ${e.message}")
                    null
                }
            } ?: emptyList()

            Log.d(TAG, "Found ${files.size} items in $fullPath")
            Result.success(files)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to list directory: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun getFileInfo(path: String): Result<SmbFileInfo> = withContext(Dispatchers.IO) {
        try {
            val ctx = context ?: return@withContext Result.failure(
                IllegalStateException("Not connected. Call connect() first.")
            )
            val config = currentConfig ?: return@withContext Result.failure(
                IllegalStateException("No configuration available.")
            )

            val fullPath = config.toSmbUrl() + path.trimStart('/')
            val smbFile = SmbFile(fullPath, ctx)

            if (!smbFile.exists()) {
                return@withContext Result.failure(
                    IllegalArgumentException("File does not exist: $fullPath")
                )
            }

            val fileName = smbFile.name.trimEnd('/')
            val fileInfo = SmbFileInfo(
                name = fileName,
                path = path,
                isDirectory = smbFile.isDirectory,
                size = if (smbFile.isDirectory) 0 else smbFile.length(),
                lastModified = smbFile.lastModified(),
                extension = if (smbFile.isDirectory) "" else fileName.substringAfterLast('.', "")
            )

            Result.success(fileInfo)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get file info: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun openInputStream(path: String): Result<InputStream> = withContext(Dispatchers.IO) {
        try {
            val ctx = context ?: return@withContext Result.failure(
                IllegalStateException("Not connected. Call connect() first.")
            )
            val config = currentConfig ?: return@withContext Result.failure(
                IllegalStateException("No configuration available.")
            )

            val fullPath = config.toSmbUrl() + path.trimStart('/')
            Log.d(TAG, "Opening input stream for: $fullPath")

            val smbFile = SmbFile(fullPath, ctx)

            if (!smbFile.exists()) {
                return@withContext Result.failure(
                    IllegalArgumentException("File does not exist: $fullPath")
                )
            }

            if (smbFile.isDirectory) {
                return@withContext Result.failure(
                    IllegalArgumentException("Path is a directory, not a file: $fullPath")
                )
            }

            val inputStream = smbFile.inputStream
            Result.success(inputStream)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to open input stream: ${e.message}", e)
            Result.failure(e)
        }
    }

    suspend fun isConnected(): Boolean = withContext(Dispatchers.IO) {
        try {
            if (context == null || currentConfig == null) {
                return@withContext false
            }

            // Try to access the root share to verify connection
            val smbFile = SmbFile(currentConfig!!.toSmbUrl(), context)
            smbFile.exists()
        } catch (e: Exception) {
            Log.w(TAG, "Connection check failed: ${e.message}")
            false
        }
    }

    fun disconnect() {
        Log.d(TAG, "Disconnecting SMB client")
        context = null
        currentConfig = null
    }

    fun getCurrentConfig(): SmbConfig? = currentConfig
}

