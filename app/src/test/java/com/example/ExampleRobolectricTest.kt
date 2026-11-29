package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.edupixel.EduPixelNativeGateway
import com.example.edupixel.EduPixelRuntime
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  private lateinit var context: Context

  @Before
  fun setUp() {
    context = ApplicationProvider.getApplicationContext()
    EduPixelRuntime.resetForTesting()
  }

  @After
  fun tearDown() {
    EduPixelRuntime.resetForTesting()
  }

  @Test
  fun `app name matches EduPixel`() {
    assertEquals("EduPixel", context.getString(R.string.app_name))
  }

  @Test
  fun `prepareAssets extracts bundled web tree and preserves data dir`() {
    val publicDir = EduPixelRuntime.prepareAssets(context)
    assertTrue(File(publicDir, "index.html").isFile)
    assertTrue(File(publicDir, "login.html").isFile)
    assertTrue(File(publicDir, "reports/grades.html").isFile)
    assertTrue(File(publicDir, "transcript/index.html").isFile)
    assertTrue(File(publicDir, "icons/LICENSE.md").isFile)
  }

  @Test
  fun `runtime start stop restart and close follow GraalVM isolate lifecycle`() {
    val fakeGateway = FakeGateway(portToReturn = 43210)
    EduPixelRuntime.gatewayFactory = { fakeGateway }

    val started = EduPixelRuntime.start(context).get(5, TimeUnit.SECONDS)
    assertEquals(43210, started.port)
    assertEquals("http://127.0.0.1:43210/", started.baseUrl)
    assertEquals(1, fakeGateway.isolateCreates)
    assertEquals(1, fakeGateway.starts)

    val restarted = EduPixelRuntime.restart(context).get(5, TimeUnit.SECONDS)
    assertEquals(43210, restarted.port)
    assertEquals(1, fakeGateway.isolateCreates)
    assertEquals(1, fakeGateway.stops)
    assertEquals(2, fakeGateway.starts)

    EduPixelRuntime.close().get(5, TimeUnit.SECONDS)
    assertEquals(2, fakeGateway.stops)
    assertEquals(1, fakeGateway.tearDowns)
  }

  @Test
  fun `runtime surfaces native diagnostic when start fails`() {
    val fakeGateway = FakeGateway(
      portToReturn = -1,
      lastErrorText = "java.lang.IllegalStateException: Missing sqlite driver",
    )
    EduPixelRuntime.gatewayFactory = { fakeGateway }

    val failure = runCatching {
      EduPixelRuntime.start(context).get(5, TimeUnit.SECONDS)
    }.exceptionOrNull()

    assertTrue(
      failure?.cause?.message?.contains("Missing sqlite driver") == true,
    )
  }

  private class FakeGateway(
    private val portToReturn: Int,
    private val lastErrorText: String = "",
  ) : EduPixelNativeGateway {
    var isolateCreates = 0
    var starts = 0
    var stops = 0
    var tearDowns = 0
    private var running = false
    private var currentPort = 0

    override fun createIsolate(): Result<Long> {
      isolateCreates++
      return Result.success(1001L)
    }

    override fun apiVersion(threadHandle: Long): Int = 1

    override fun start(threadHandle: Long, dataDir: String, assetsDir: String, port: Int): Int {
      starts++
      assertTrue(File(assetsDir, "index.html").isFile)
      if (portToReturn <= 0) {
        return portToReturn
      }
      running = true
      currentPort = portToReturn
      return currentPort
    }

    override fun stop(threadHandle: Long): Int {
      stops++
      running = false
      currentPort = 0
      return 0
    }

    override fun isRunning(threadHandle: Long): Boolean = running

    override fun getPort(threadHandle: Long): Int = currentPort

    override fun getLastError(threadHandle: Long): String = lastErrorText

    override fun tearDownIsolate(threadHandle: Long): Int {
      tearDowns++
      return 0
    }
  }
}
