package com.example.edupixel

import android.content.Context
import android.content.res.AssetManager
import android.net.Uri
import android.net.wifi.WifiManager
import android.util.Log
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

data class EduPixelServerInfo(
  val port: Int,
  val healthOk: Boolean,
) {
  val baseUrl: String
    get() = "http://127.0.0.1:$port/"
}

internal interface MulticastLockHandle {
  fun acquire()
  fun release()
}

private class WifiMulticastLockHandle(
  private val lock: WifiManager.MulticastLock,
) : MulticastLockHandle {
  override fun acquire() {
    if (!lock.isHeld) {
      lock.acquire()
      Log.i(TAG, "Acquired WifiManager.MulticastLock")
    }
  }

  override fun release() {
    if (lock.isHeld) {
      lock.release()
      Log.i(TAG, "Released WifiManager.MulticastLock")
    }
  }

  private companion object {
    const val TAG = "EduPixelRuntime"
  }
}

/**
 * Process-wide single-thread lifecycle owner for the EduPixel GraalVM isolate and HTTP server.
 * All native calls execute exclusively on [worker] so the GraalVM isolate-thread handle never
 * crosses OS threads.
 */
object EduPixelRuntime {
  private const val TAG = "EduPixelRuntime"
  private const val EXPECTED_ABI_VERSION = 1
  private const val ASSETS_ROOT = "edupixel/public"
  private const val UI_BUILD_TAG = "46214331510-1"
  private const val MULTICAST_LOCK_TAG = "EduPixelMulticastLock"
  private val SQLITE_HEADER = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)

  @Volatile
  internal var gatewayFactory: () -> EduPixelNativeGateway = { JnaEduPixelGateway() }

  @Volatile
  internal var multicastLockFactory: (Context) -> MulticastLockHandle? = { context ->
    val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    if (wifiManager == null) {
      Log.w(TAG, "WifiManager unavailable; cannot create MulticastLock for JmDNS")
      null
    } else {
      val lock = wifiManager.createMulticastLock(MULTICAST_LOCK_TAG).apply {
        setReferenceCounted(false)
      }
      WifiMulticastLockHandle(lock)
    }
  }

  private val worker: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
    Thread(runnable, "edupixel-native-worker").apply { isDaemon = true }
  }

  private var gateway: EduPixelNativeGateway? = null
  private var threadHandle: Long? = null
  private var multicastLock: MulticastLockHandle? = null
  private var terminal = false

  private fun acquireMulticastLock(app: Context) {
    runCatching {
      val lock = multicastLock ?: multicastLockFactory(app)?.also { multicastLock = it }
      lock?.acquire()
    }.onFailure { err ->
      Log.e(TAG, "Failed to acquire WifiManager.MulticastLock", err)
    }
  }

  private fun releaseMulticastLock() {
    val lock = multicastLock ?: return
    runCatching {
      lock.release()
    }.onFailure { err ->
      Log.e(TAG, "Failed to release WifiManager.MulticastLock", err)
    }
    multicastLock = null
  }

  internal fun prepareAssets(context: Context): File {
    val versionDir = File(context.filesDir, "edupixel-ui/$UI_BUILD_TAG")
    val publicDir = File(versionDir, "public")
    val marker = File(versionDir, ".ready")
    val indexFile = File(publicDir, "index.html")
    if (marker.isFile && marker.readText() == UI_BUILD_TAG && indexFile.isFile) {
      return publicDir
    }

    // Only the versioned disposable UI directory is cleared; user database in edupixel-data is untouched.
    check(!versionDir.exists() || versionDir.deleteRecursively()) {
      "Unable to clean stale EduPixel UI directory"
    }
    copyAssetTree(context.assets, ASSETS_ROOT, publicDir)
    check(indexFile.isFile) { "Missing extracted public/index.html" }
    marker.writeText(UI_BUILD_TAG)
    return publicDir
  }

  private fun copyAssetTree(assets: AssetManager, assetPath: String, target: File) {
    val children = assets.list(assetPath).orEmpty()
    if (children.isNotEmpty()) {
      check(target.isDirectory || target.mkdirs()) {
        "Unable to create asset directory: ${target.absolutePath}"
      }
      for (child in children) {
        copyAssetTree(assets, "$assetPath/$child", File(target, child))
      }
    } else {
      val parent = target.parentFile
      check(parent != null && (parent.isDirectory || parent.mkdirs())) {
        "Unable to create parent directory for ${target.absolutePath}"
      }
      assets.open(assetPath).use { input ->
        target.outputStream().use { output -> input.copyTo(output) }
      }
    }
  }

  private fun ensureIsolate(): Pair<EduPixelNativeGateway, Long> {
    val activeGateway = gateway ?: gatewayFactory().also { gateway = it }
    val existingThread = threadHandle
    if (existingThread != null) {
      return activeGateway to existingThread
    }
    val created = activeGateway.createIsolate().getOrElse { err ->
      throw IllegalStateException(
        err.message ?: "Unable to initialize GraalVM isolate",
        err,
      )
    }
    val abiVersion = activeGateway.apiVersion(created)
    if (abiVersion != EXPECTED_ABI_VERSION) {
      activeGateway.tearDownIsolate(created)
      throw IllegalStateException("Unsupported EduPixel ABI version: $abiVersion")
    }
    threadHandle = created
    return activeGateway to created
  }

  private fun checkHealth(port: Int): Boolean {
    return runCatching {
      val conn = URL("http://127.0.0.1:$port/api/health").openConnection() as HttpURLConnection
      conn.connectTimeout = 1500
      conn.readTimeout = 1500
      conn.requestMethod = "GET"
      try {
        conn.responseCode == HttpURLConnection.HTTP_OK
      } finally {
        conn.disconnect()
      }
    }.getOrDefault(false)
  }

  private fun startInternal(
    app: Context,
    port: Int,
    onPhaseChange: ((String) -> Unit)?,
  ): EduPixelServerInfo {
    check(!terminal) { "EduPixel runtime has already been closed" }
    require(port in 0..65535) { "Invalid port: $port" }

    onPhaseChange?.invoke("assets")
    val dataDir = File(app.filesDir, "edupixel-data")
    val assetsDir = prepareAssets(app)

    onPhaseChange?.invoke("server")
    val (nativeApi, thread) = ensureIsolate()
    if (nativeApi.isRunning(thread)) {
      val currentPort = nativeApi.getPort(thread)
      check(port == 0 || currentPort == port) {
        "EduPixel is already running on port $currentPort"
      }
      acquireMulticastLock(app)
      return EduPixelServerInfo(
        port = currentPort,
        healthOk = checkHealth(currentPort),
      )
    }

    // Acquire multicast lock before starting the native server (and JmDNS) and retain while running.
    acquireMulticastLock(app)
    val actualPort = try {
      nativeApi.start(
        threadHandle = thread,
        dataDir = dataDir.absolutePath,
        assetsDir = assetsDir.absolutePath,
        port = port,
      )
    } catch (err: Throwable) {
      releaseMulticastLock()
      throw err
    }
    if (actualPort <= 0) {
      releaseMulticastLock()
      val detail = nativeApi.getLastError(thread).ifBlank {
        "EduPixel native server failed to start (code $actualPort)"
      }
      Log.e(TAG, "EduPixel server start failed: $detail")
      throw IllegalStateException(detail)
    }
    return EduPixelServerInfo(port = actualPort, healthOk = checkHealth(actualPort))
  }

  private fun stopInternal() {
    check(!terminal) { "EduPixel runtime has already been closed" }
    try {
      val nativeApi = gateway ?: return
      val thread = threadHandle ?: return
      val rc = nativeApi.stop(thread)
      if (rc != 0) {
        val detail = nativeApi.getLastError(thread).ifBlank {
          "EduPixel stop failed with code $rc"
        }
        throw IllegalStateException(detail)
      }
    } finally {
      releaseMulticastLock()
    }
  }

  internal fun isValidSqliteFile(file: File): Boolean {
    if (!file.isFile || file.length() < SQLITE_HEADER.size) return false
    val header = ByteArray(SQLITE_HEADER.size)
    file.inputStream().use { input ->
      var offset = 0
      while (offset < header.size) {
        val read = input.read(header, offset, header.size - offset)
        if (read <= 0) return false
        offset += read
      }
    }
    return header.contentEquals(SQLITE_HEADER)
  }

  internal fun replaceDatabaseFile(dataDir: File, sourceStream: InputStream, tempFile: File) {
    try {
      sourceStream.use { input ->
        tempFile.outputStream().use { output ->
          input.copyTo(output)
        }
      }
      require(isValidSqliteFile(tempFile)) {
        "فایل انتخاب‌شده یک دیتابیس معتبر SQLite نیست."
      }
      check(dataDir.isDirectory || dataDir.mkdirs()) {
        "Unable to prepare EduPixel data directory"
      }
      // Remove stale SQLite journal/WAL/SHM sidecar files before replacing school.db.
      listOf("school.db-wal", "school.db-shm", "school.db-journal").forEach { sidecar ->
        val sidecarFile = File(dataDir, sidecar)
        if (sidecarFile.exists()) {
          sidecarFile.delete()
        }
      }
      val targetDb = File(dataDir, "school.db")
      tempFile.inputStream().use { input ->
        targetDb.outputStream().use { output ->
          input.copyTo(output)
        }
      }
    } finally {
      if (tempFile.exists()) {
        tempFile.delete()
      }
    }
  }

  fun start(
    context: Context,
    port: Int = 0,
    onPhaseChange: ((String) -> Unit)? = null,
  ): CompletableFuture<EduPixelServerInfo> {
    val app = context.applicationContext
    return CompletableFuture.supplyAsync({
      startInternal(app, port, onPhaseChange)
    }, worker)
  }

  fun stop(): CompletableFuture<Unit> =
    CompletableFuture.supplyAsync({
      stopInternal()
    }, worker)

  fun restart(
    context: Context,
    onPhaseChange: ((String) -> Unit)? = null,
  ): CompletableFuture<EduPixelServerInfo> {
    val app = context.applicationContext
    return CompletableFuture.supplyAsync({
      stopInternal()
      startInternal(app, 0, onPhaseChange)
    }, worker)
  }

  /**
   * Validates the selected SQLite database, stops the running native server, replaces `school.db`
   * (clearing stale WAL/SHM sidecars), and restarts the server on the new database.
   */
  fun replaceDatabase(
    context: Context,
    sourceUri: Uri,
    onPhaseChange: ((String) -> Unit)? = null,
  ): CompletableFuture<EduPixelServerInfo> {
    val app = context.applicationContext
    return CompletableFuture.supplyAsync({
      check(!terminal) { "EduPixel runtime has already been closed" }
      val tempDb = File(app.cacheDir, "edupixel-import.db.tmp")
      val inputStream = app.contentResolver.openInputStream(sourceUri)
        ?: throw IllegalStateException("دسترسی به فایل دیتابیس انتخاب‌شده ممکن نشد.")

      try {
        inputStream.use { stream ->
          tempDb.outputStream().use { output ->
            stream.copyTo(output)
          }
        }
        require(isValidSqliteFile(tempDb)) {
          "فایل انتخاب‌شده یک دیتابیس معتبر SQLite نیست."
        }

        // Stop the native server cleanly before modifying school.db on disk.
        stopInternal()

        val dataDir = File(app.filesDir, "edupixel-data")
        check(dataDir.isDirectory || dataDir.mkdirs()) {
          "Unable to create EduPixel data directory"
        }
        listOf("school.db-wal", "school.db-shm", "school.db-journal").forEach { sidecar ->
          val sidecarFile = File(dataDir, sidecar)
          if (sidecarFile.exists()) {
            sidecarFile.delete()
          }
        }
        val targetDb = File(dataDir, "school.db")
        tempDb.inputStream().use { input ->
          targetDb.outputStream().use { output ->
            input.copyTo(output)
          }
        }
      } finally {
        if (tempDb.exists()) {
          tempDb.delete()
        }
      }

      startInternal(app, 0, onPhaseChange)
    }, worker)
  }

  fun close(): CompletableFuture<Unit> =
    CompletableFuture.supplyAsync({
      if (terminal) return@supplyAsync Unit
      terminal = true
      try {
        val nativeApi = gateway ?: return@supplyAsync Unit
        val thread = threadHandle ?: return@supplyAsync Unit
        val stopRc = nativeApi.stop(thread)
        if (stopRc != 0) {
          val detail = nativeApi.getLastError(thread).ifBlank {
            "EduPixel stop failed with code $stopRc"
          }
          throw IllegalStateException(detail)
        }
        val tearDownRc = nativeApi.tearDownIsolate(thread)
        threadHandle = null
        if (tearDownRc != 0) {
          throw IllegalStateException("graal_tear_down_isolate failed with code $tearDownRc")
        }
      } finally {
        releaseMulticastLock()
      }
    }, worker)

  internal fun resetForTesting() {
    worker.submit {
      releaseMulticastLock()
      gateway = null
      threadHandle = null
      terminal = false
    }.get()
  }
}
