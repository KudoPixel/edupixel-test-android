package com.example

import com.example.edupixel.EduPixelRuntime
import com.example.edupixel.EduPixelServerInfo
import com.example.edupixel.HotspotDetectionInput
import com.example.edupixel.HotspotIpResolver
import com.example.edupixel.NetworkInterfaceSnapshot
import java.io.ByteArrayInputStream
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {
  @Test
  fun serverInfoBuildsLoopbackUrl() {
    val info = EduPixelServerInfo(port = 8080, healthOk = true)
    assertEquals("http://127.0.0.1:8080/", info.baseUrl)
    assertTrue(info.healthOk)
  }

  @Test
  fun uiStateModelsLifecycleTransitions() {
    val starting = EduPixelUiState.Starting(StartupPhase.REPLACING_DATABASE)
    val running = EduPixelUiState.Running(
      serverInfo = EduPixelServerInfo(port = 9001, healthOk = false),
      hostIp = "192.168.43.1",
      isHotspotIp = true,
      serverGeneration = 2,
    )
    val reloaded = running.copy(reloadNonce = running.reloadNonce + 1)
    val error = EduPixelUiState.Error("Port binding failed")

    assertEquals(StartupPhase.REPLACING_DATABASE, starting.phase)
    assertEquals("192.168.43.1", running.hostIp)
    assertTrue(running.isHotspotIp)
    assertEquals(1, reloaded.reloadNonce)
    assertEquals(2, reloaded.serverGeneration)
    assertFalse(running.serverInfo.healthOk)
    assertEquals("Port binding failed", error.message)
  }

  @Test
  fun hotspotResolverReturnsLoopbackWhenHotspotOffAndWifiClientConnected() {
    val resolved = HotspotIpResolver.resolveFromInput(
      HotspotDetectionInput(
        interfaces = listOf(
          NetworkInterfaceSnapshot("lo", isUp = true, isLoopback = true, isPointToPoint = false, ipv4Addresses = listOf("127.0.0.1")),
          NetworkInterfaceSnapshot("wlan0", isUp = true, isLoopback = false, isPointToPoint = false, ipv4Addresses = listOf("192.168.1.25")),
          NetworkInterfaceSnapshot("rmnet_data0", isUp = true, isLoopback = false, isPointToPoint = true, ipv4Addresses = listOf("10.12.34.56")),
        ),
        activeWifiClientInterfaces = setOf("wlan0"),
        activeNonHotspotClientInterfaces = setOf("rmnet_data0"),
        isWifiClientEnabled = true,
        isWifiApEnabled = false,
      ),
    )

    assertEquals(HotspotIpResolver.LOOPBACK_IP, resolved.address)
    assertFalse(resolved.isHotspot)
  }

  @Test
  fun hotspotResolverDetectsDedicatedSoftApInterfaces() {
    val samsungHotspot = HotspotIpResolver.resolveFromInput(
      HotspotDetectionInput(
        interfaces = listOf(
          NetworkInterfaceSnapshot("wlan0", isUp = true, isLoopback = false, isPointToPoint = false, ipv4Addresses = listOf("192.168.1.25")),
          NetworkInterfaceSnapshot("swlan0", isUp = true, isLoopback = false, isPointToPoint = false, ipv4Addresses = listOf("192.168.153.1")),
        ),
        activeWifiClientInterfaces = setOf("wlan0"),
        activeNonHotspotClientInterfaces = emptySet(),
        isWifiClientEnabled = true,
        isWifiApEnabled = true,
      ),
    )
    assertEquals("192.168.153.1", samsungHotspot.address)
    assertTrue(samsungHotspot.isHotspot)

    val bridgedHotspot = HotspotIpResolver.resolveFromInput(
      HotspotDetectionInput(
        interfaces = listOf(
          NetworkInterfaceSnapshot("ap_br_wlan2", isUp = true, isLoopback = false, isPointToPoint = false, ipv4Addresses = listOf("192.168.43.1")),
          NetworkInterfaceSnapshot("ap0", isUp = true, isLoopback = false, isPointToPoint = false, ipv4Addresses = listOf("192.168.49.1")),
        ),
        activeWifiClientInterfaces = emptySet(),
        activeNonHotspotClientInterfaces = emptySet(),
        isWifiClientEnabled = false,
        isWifiApEnabled = null,
      ),
    )
    assertEquals("192.168.43.1", bridgedHotspot.address)
    assertTrue(bridgedHotspot.isHotspot)
  }

  @Test
  fun hotspotResolverSupportsSingleInterfaceWlan0FallbackOnlyWhenSoftApActive() {
    val wlan0Hotspot = HotspotIpResolver.resolveFromInput(
      HotspotDetectionInput(
        interfaces = listOf(
          NetworkInterfaceSnapshot("wlan0", isUp = true, isLoopback = false, isPointToPoint = false, ipv4Addresses = listOf("192.168.43.1")),
        ),
        activeWifiClientInterfaces = emptySet(),
        activeNonHotspotClientInterfaces = emptySet(),
        isWifiClientEnabled = false,
        isWifiApEnabled = true,
      ),
    )
    assertEquals("192.168.43.1", wlan0Hotspot.address)
    assertTrue(wlan0Hotspot.isHotspot)
  }

  @Test
  fun replaceDatabaseFileValidatesSqliteHeaderAndClearsSidecars() {
    val tempRoot = Files.createTempDirectory("edupixel-db-test").toFile()
    try {
      val dataDir = File(tempRoot, "edupixel-data").apply { mkdirs() }
      File(dataDir, "school.db").writeText("old-db")
      File(dataDir, "school.db-wal").writeText("stale-wal")
      File(dataDir, "school.db-shm").writeText("stale-shm")

      val validBytes = "SQLite format 3\u0000payload".toByteArray(Charsets.US_ASCII)
      val tempImport = File(tempRoot, "import.tmp")
      EduPixelRuntime.replaceDatabaseFile(
        dataDir = dataDir,
        sourceStream = ByteArrayInputStream(validBytes),
        tempFile = tempImport,
      )

      assertArrayEquals(validBytes, File(dataDir, "school.db").readBytes())
      assertFalse(File(dataDir, "school.db-wal").exists())
      assertFalse(File(dataDir, "school.db-shm").exists())
      assertFalse(tempImport.exists())

      val invalidError = runCatching {
        EduPixelRuntime.replaceDatabaseFile(
          dataDir = dataDir,
          sourceStream = ByteArrayInputStream("not-sqlite".toByteArray()),
          tempFile = tempImport,
        )
      }.exceptionOrNull()
      assertTrue(invalidError is IllegalArgumentException)
      assertArrayEquals(validBytes, File(dataDir, "school.db").readBytes())
    } finally {
      tempRoot.deleteRecursively()
    }
  }

  @Test
  fun printOverrideScriptAndJobNameAreWellFormed() {
    assertTrue(WINDOW_PRINT_OVERRIDE_JS.contains("window.print = function()"))
    assertTrue(WINDOW_PRINT_OVERRIDE_JS.contains("EduPixelPrintBridge"))
    assertTrue(WINDOW_PRINT_OVERRIDE_JS.contains("beforeprint"))
    assertEquals("EduPixel - کارنامه", buildPrintJobName("EduPixel", "  کارنامه  "))
    assertEquals("EduPixel Document", buildPrintJobName("EduPixel", "   "))
    assertEquals("EduPixel Document", buildPrintJobName("EduPixel", null))
  }
}
