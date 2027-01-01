package com.supportlauncher.mobile.emulator

import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.SmbConfig
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.common.SMBRuntimeException
import com.hierynomus.smbj.share.DiskShare
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.util.EnumSet
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

data class NasConfig(
    val hostPrimary: String,
    val hostSecondary: String,
    val shareName: String,
    val folderPath: String,
    val username: String,
    val password: String,
) {
    fun candidateHosts(): List<String> =
        listOf(hostPrimary.trim(), hostSecondary.trim())
            .filter { it.isNotEmpty() }
            .distinct()
}

data class NasListGamesResult(
    val connectedHost: String,
    val games: List<NasPsGame>,
)

object SmbNasClient {
    private const val SMB_PORT = 445
    private const val TCP_TIMEOUT_MS = 2500
    private const val SMB_TIMEOUT_SEC = 5L
    private const val SMB_SO_TIMEOUT_SEC = 15L
    private const val DOWNLOAD_BUFFER_SIZE = 64 * 1024
    private const val FILE_ATTRIBUTE_DIRECTORY = 0x10L

    const val ERROR_UNREACHABLE = "NAS につながりません（外では Tailscale をオンにしてください）"

    private fun buildClient(): SMBClient {
        val config = SmbConfig.builder()
            .withTimeout(SMB_TIMEOUT_SEC, TimeUnit.SECONDS)
            .withSoTimeout(SMB_SO_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
        return SMBClient(config)
    }

    private fun isTcpReachable(host: String): Boolean {
        return runCatching {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, SMB_PORT), TCP_TIMEOUT_MS)
                true
            }
        }.getOrDefault(false)
    }

    private fun buildAuthContext(config: NasConfig): AuthenticationContext {
        val user = config.username.trim()
        return if (user.isEmpty()) {
            AuthenticationContext.anonymous()
        } else {
            AuthenticationContext(user, config.password.toCharArray(), "")
        }
    }

    private fun normalizeFolderPath(folderPath: String): String {
        return folderPath.trim()
            .replace('/', '\\')
            .trim('\\')
    }

    private fun joinSmbPath(base: String, child: String): String {
        val cleanChild = child.trim().replace('/', '\\').trim('\\')
        return if (base.isEmpty()) cleanChild else "$base\\$cleanChild"
    }

    private fun <T> withConnectedShare(
        config: NasConfig,
        preferredHost: String? = null,
        block: (connectedHost: String, share: DiskShare, normalizedFolder: String) -> T,
    ): T {
        val hosts = buildList {
            val pref = preferredHost?.trim().orEmpty()
            if (pref.isNotEmpty()) add(pref)
            for (h in config.candidateHosts()) {
                if (h !in this) add(h)
            }
        }
        if (hosts.isEmpty()) {
            throw IOException(ERROR_UNREACHABLE)
        }

        val shareName = config.shareName.trim()
        if (shareName.isEmpty()) {
            throw IOException("NAS の共有名が設定されていません")
        }
        val normalizedFolder = normalizeFolderPath(config.folderPath)
        val auth = buildAuthContext(config)

        var lastAuthOrShareError: Exception? = null
        for (host in hosts) {
            if (!isTcpReachable(host)) {
                continue
            }
            val client = buildClient()
            try {
                client.connect(host).use { connection ->
                    val session = try {
                        connection.authenticate(auth)
                    } catch (e: Exception) {
                        lastAuthOrShareError = IOException("NAS のユーザー名またはパスワードを確認してください", e)
                        return@use
                    }
                    session.use { s ->
                        val share = try {
                            s.connectShare(shareName) as? DiskShare
                                ?: throw IOException("NAS の共有フォルダ「$shareName」を開けません")
                        } catch (e: SMBRuntimeException) {
                            lastAuthOrShareError = IOException("NAS の共有フォルダ「$shareName」を開けません", e)
                            return@use
                        }
                        share.use { diskShare ->
                            return block(host, diskShare, normalizedFolder)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SMBRuntimeException) {
                if (lastAuthOrShareError == null) {
                    lastAuthOrShareError = IOException("NAS のフォルダ「$normalizedFolder」にアクセスできません", e)
                }
            } catch (e: IOException) {
                if (lastAuthOrShareError == null) {
                    lastAuthOrShareError = e
                }
            } finally {
                runCatching { client.close() }
            }
        }

        throw lastAuthOrShareError ?: IOException(ERROR_UNREACHABLE)
    }

    private fun readRemoteFileToLocal(
        share: DiskShare,
        remotePath: String,
        destFile: File,
        onBytesRead: (Long) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        val smbFile = share.openFile(
            remotePath,
            EnumSet.of(AccessMask.GENERIC_READ),
            null,
            SMB2ShareAccess.ALL,
            SMB2CreateDisposition.FILE_OPEN,
            null,
        )
        smbFile.use { remote ->
            remote.inputStream.use { input ->
                FileOutputStream(destFile).use { output ->
                    val buffer = ByteArray(DOWNLOAD_BUFFER_SIZE)
                    while (true) {
                        if (isCancelled()) {
                            throw CancellationException("ダウンロードがキャンセルされました")
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break
                        output.write(buffer, 0, read)
                        onBytesRead(read.toLong())
                    }
                }
            }
        }
    }

    /**
     * Lists 1-folder-per-game directories under `config.folderPath` (read-only),
     * builds the PS game catalog, and caches missing `.png` boxarts into `psBoxartsDir`.
     */
    fun listPsRomGames(
        config: NasConfig,
        psBoxartsDir: File? = null,
    ): NasListGamesResult {
        return withConnectedShare(config) { host, share, folder ->
            if (folder.isNotEmpty() && !share.folderExists(folder)) {
                throw IOException("NAS のフォルダ「$folder」が見つかりません")
            }

            val topEntries = share.list(folder)
            val folderListings = mutableListOf<NasFolderListing>()

            for (entry in topEntries) {
                val subName = entry.fileName
                if ((entry.fileAttributes and FILE_ATTRIBUTE_DIRECTORY) == 0L) continue
                if (PsNasCatalog.isSkippableFolderName(subName)) continue

                val subPath = joinSmbPath(folder, subName)
                val subEntries = runCatching { share.list(subPath) }.getOrNull() ?: continue
                val files = subEntries.mapNotNull { info ->
                    val name = info.fileName
                    if (name == "." || name == "..") return@mapNotNull null
                    if ((info.fileAttributes and FILE_ATTRIBUTE_DIRECTORY) != 0L) return@mapNotNull null
                    NasRomFile(fileName = name, sizeBytes = info.endOfFile)
                }
                folderListings.add(NasFolderListing(folderName = subName, files = files))
            }

            val games = PsNasCatalog.buildCatalogFromFolders(folderListings)

            if (psBoxartsDir != null) {
                psBoxartsDir.mkdirs()
                for (game in games) {
                    val pngName = game.boxartFileName ?: continue
                    val destPng = File(psBoxartsDir, "${game.gameId}.png")
                    if (destPng.isFile && destPng.length() > 0L) continue

                    val tmpPng = File(psBoxartsDir, ".tmp_${System.nanoTime()}.png")
                    val remotePngPath = joinSmbPath(joinSmbPath(folder, game.folderName), pngName)
                    val ok = runCatching {
                        readRemoteFileToLocal(
                            share = share,
                            remotePath = remotePngPath,
                            destFile = tmpPng,
                            onBytesRead = {},
                            isCancelled = { false },
                        )
                        if (tmpPng.isFile && tmpPng.length() > 0L) {
                            if (destPng.exists()) destPng.delete()
                            if (!tmpPng.renameTo(destPng)) {
                                tmpPng.copyTo(destPng, overwrite = true)
                                tmpPng.delete()
                            }
                        } else {
                            tmpPng.delete()
                        }
                    }.isSuccess
                    if (!ok) {
                        tmpPng.delete()
                    }
                }
            }

            NasListGamesResult(connectedHost = host, games = games)
        }
    }

    fun downloadFileReadOnly(
        config: NasConfig,
        preferredHost: String?,
        remoteRelativePath: String,
        destFile: File,
        onBytesRead: (Long) -> Unit,
        isCancelled: () -> Boolean,
    ): String {
        return withConnectedShare(config, preferredHost) { host, share, folder ->
            val remotePath = joinSmbPath(folder, remoteRelativePath)
            readRemoteFileToLocal(share, remotePath, destFile, onBytesRead, isCancelled)
            host
        }
    }
}
