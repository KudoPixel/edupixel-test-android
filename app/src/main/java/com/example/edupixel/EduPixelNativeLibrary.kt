package com.example.edupixel

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference

/**
 * Direct JNA binding to the C ABI exported by `libedupixel.so` (Build 17 / ABI v1)
 * and its GraalVM Native Image isolate lifecycle functions.
 */
@Suppress("FunctionName")
internal interface EduPixelNativeLibrary : Library {
  fun graal_create_isolate(
    params: Pointer?,
    isolate: PointerByReference,
    thread: PointerByReference,
  ): Int

  fun graal_tear_down_isolate(thread: Pointer): Int

  fun edupixel_start(
    thread: Pointer,
    dataDirectory: ByteArray,
    assetsDirectory: ByteArray,
    requestedPort: Int,
  ): Int

  fun edupixel_stop(thread: Pointer): Int

  fun edupixel_is_running(thread: Pointer): Int

  fun edupixel_get_port(thread: Pointer): Int

  fun edupixel_api_version(thread: Pointer): Int

  fun edupixel_get_last_error(thread: Pointer, buffer: Pointer?, capacity: Int): Int
}

internal interface EduPixelNativeGateway {
  fun createIsolate(): Result<Long>

  fun apiVersion(threadHandle: Long): Int

  fun start(threadHandle: Long, dataDir: String, assetsDir: String, port: Int): Int

  fun stop(threadHandle: Long): Int

  fun isRunning(threadHandle: Long): Boolean

  fun getPort(threadHandle: Long): Int

  fun getLastError(threadHandle: Long): String

  fun tearDownIsolate(threadHandle: Long): Int
}

internal class JnaEduPixelGateway : EduPixelNativeGateway {
  private val lib: EduPixelNativeLibrary by lazy {
    Native.load("edupixel", EduPixelNativeLibrary::class.java)
  }

  override fun createIsolate(): Result<Long> = runCatching {
    val isolateRef = PointerByReference()
    val threadRef = PointerByReference()
    val rc = lib.graal_create_isolate(Pointer.NULL, isolateRef, threadRef)
    check(rc == 0) { "graal_create_isolate failed with code $rc" }
    val ptr = threadRef.value ?: error("graal_create_isolate returned null thread handle")
    Pointer.nativeValue(ptr)
  }

  override fun apiVersion(threadHandle: Long): Int =
    lib.edupixel_api_version(Pointer.createConstant(threadHandle))

  override fun start(threadHandle: Long, dataDir: String, assetsDir: String, port: Int): Int {
    val dataBytes = toNullTerminatedUtf8(dataDir)
    val assetsBytes = toNullTerminatedUtf8(assetsDir)
    return lib.edupixel_start(Pointer.createConstant(threadHandle), dataBytes, assetsBytes, port)
  }

  override fun stop(threadHandle: Long): Int =
    lib.edupixel_stop(Pointer.createConstant(threadHandle))

  override fun isRunning(threadHandle: Long): Boolean =
    lib.edupixel_is_running(Pointer.createConstant(threadHandle)) == 1

  override fun getPort(threadHandle: Long): Int =
    lib.edupixel_get_port(Pointer.createConstant(threadHandle))

  override fun getLastError(threadHandle: Long): String {
    val threadPtr = Pointer.createConstant(threadHandle)
    val required = lib.edupixel_get_last_error(threadPtr, null, 0)
    if (required <= 1) return ""
    val buffer = Memory(required.toLong())
    val copiedRequired = lib.edupixel_get_last_error(threadPtr, buffer, required)
    if (copiedRequired > required || copiedRequired <= 1) {
      return ""
    }
    return buffer.getByteArray(0L, copiedRequired - 1).toString(Charsets.UTF_8)
  }

  override fun tearDownIsolate(threadHandle: Long): Int =
    lib.graal_tear_down_isolate(Pointer.createConstant(threadHandle))

  private fun toNullTerminatedUtf8(path: String): ByteArray {
    val raw = path.toByteArray(Charsets.UTF_8)
    require(raw.isNotEmpty() && raw.none { it == 0.toByte() }) {
      "Invalid UTF-8 native path"
    }
    return raw + 0.toByte()
  }
}
