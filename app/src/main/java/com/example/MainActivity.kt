package com.example

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import android.os.Bundle
import android.print.PrintAttributes
import android.print.PrintManager
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDp
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import com.example.ui.theme.EduPixelTheme
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    enableEdgeToEdge()
    setContent {
      EduPixelTheme {
        EduPixelHostApp()
      }
    }
  }
}

@Composable
fun EduPixelHostApp(viewModel: EduPixelViewModel = viewModel()) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val snackbarHostState = remember { SnackbarHostState() }

  val databasePickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocument(),
  ) { uri ->
    if (uri != null) {
      viewModel.replaceDatabase(uri)
    }
  }

  LaunchedEffect(viewModel) {
    viewModel.events.collect { message ->
      snackbarHostState.showSnackbar(message)
    }
  }

  Scaffold(
    modifier = Modifier.fillMaxSize(),
    contentWindowInsets = WindowInsets.safeDrawing,
    snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
  ) { innerPadding ->
    Box(
      modifier = Modifier
        .fillMaxSize()
        .padding(innerPadding),
    ) {
      when (val state = uiState) {
        is EduPixelUiState.Starting -> StartingView(phase = state.phase)
        is EduPixelUiState.Running -> {
          key(state.serverInfo.baseUrl, state.serverGeneration) {
            EduPixelWebView(
              baseUrl = state.serverInfo.baseUrl,
              port = state.serverInfo.port,
              reloadNonce = state.reloadNonce,
            )
          }

          // Only host UI element: a floating circular blurred overflow button on physical top-left.
          FloatingOverflowControl(
            hostIp = state.hostIp,
            isHotspotIp = state.isHotspotIp,
            port = state.serverInfo.port,
            onRefreshHostIp = { viewModel.refreshHostIp() },
            onReload = { viewModel.reloadWorkspace() },
            onRestartServer = { viewModel.restartServer() },
            onReplaceDatabase = { databasePickerLauncher.launch(arrayOf("*/*")) },
            modifier = Modifier
              .align(Alignment.TopStart)
              .padding(start = 12.dp, top = 10.dp),
          )
        }
        is EduPixelUiState.Error -> ErrorView(
          message = state.message,
          onRetry = { viewModel.startServer() },
        )
      }
    }
  }
}

@Composable
private fun FloatingOverflowControl(
  hostIp: String,
  isHotspotIp: Boolean,
  port: Int,
  onRefreshHostIp: () -> Unit,
  onReload: () -> Unit,
  onRestartServer: () -> Unit,
  onReplaceDatabase: () -> Unit,
  modifier: Modifier = Modifier,
) {
  var menuExpanded by remember { mutableStateOf(false) }

  val transition = updateTransition(
    targetState = menuExpanded,
    label = "floating_menu_morph",
  )
  val morphProgress by transition.animateFloat(
    transitionSpec = {
      spring(
        dampingRatio = 0.88f,
        stiffness = 440f,
      )
    },
    label = "morph_progress",
  ) { expanded -> if (expanded) 1f else 0f }

  val cornerRadius by transition.animateDp(
    transitionSpec = {
      spring(
        dampingRatio = 0.9f,
        stiffness = 440f,
      )
    },
    label = "corner_radius",
  ) { expanded -> if (expanded) 18.dp else 24.dp }

  val shadowElevation by transition.animateDp(
    transitionSpec = {
      spring(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium,
      )
    },
    label = "shadow_elevation",
  ) { expanded -> if (expanded) 14.dp else 6.dp }

  val clampedProgress = morphProgress.coerceIn(0f, 1f)
  val showMenuContent = menuExpanded || clampedProgress > 0.002f
  val iconAlpha = (1f - clampedProgress * 3.4f).coerceIn(0f, 1f)
  val iconScale = 1f - 0.35f * (1f - iconAlpha)
  val iconRotation = clampedProgress * 90f
  val menuAlpha = ((clampedProgress - 0.16f) / 0.56f).coerceIn(0f, 1f)
  val scrimAlpha = clampedProgress * 0.16f

  BackHandler(enabled = menuExpanded) {
    menuExpanded = false
  }

  // Force LTR for the anchor container so Alignment.TopStart is always physical left.
  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
    BoxWithConstraints(
      modifier = Modifier.fillMaxSize(),
    ) {
      val maxMenuWidth = (maxWidth - 24.dp).coerceAtLeast(180.dp)
      val targetMenuWidth = minOf(244.dp, maxMenuWidth)
      val collapsedSizePx = with(LocalDensity.current) { 48.dp.roundToPx() }

      if (showMenuContent) {
        val scrimInteraction = remember { MutableInteractionSource() }
        Box(
          modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .clickable(
              interactionSource = scrimInteraction,
              indication = null,
              enabled = menuExpanded,
              onClick = { menuExpanded = false },
            ),
        )
      }

      Box(modifier = modifier) {
        val interactionSource = remember { MutableInteractionSource() }
        val surfaceColor = MaterialTheme.colorScheme.surface
        val containerTint = MaterialTheme.colorScheme.primaryContainer
        val morphedShape = RoundedCornerShape(cornerRadius.coerceAtLeast(0.dp))
        val surfaceAlpha = 0.72f + (0.96f - 0.72f) * clampedProgress

        Surface(
          shape = morphedShape,
          color = surfaceColor.copy(alpha = surfaceAlpha),
          border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(
              alpha = 0.55f + 0.15f * clampedProgress,
            ),
          ),
          modifier = Modifier
            .shadow(
              elevation = shadowElevation.coerceAtLeast(0.dp),
              shape = morphedShape,
              clip = false,
            )
            .clip(morphedShape)
            .then(
              if (!menuExpanded && clampedProgress <= 0.01f) {
                Modifier
                  .clickable(
                    interactionSource = interactionSource,
                    indication = ripple(bounded = true),
                    role = Role.Button,
                    onClick = {
                      onRefreshHostIp()
                      menuExpanded = true
                    },
                  )
                  .testTag("floating_more_button")
              } else {
                Modifier.testTag("floating_more_menu")
              },
            ),
        ) {
          Box {
            // Frosted radial backdrop shared seamlessly across the morph transition
            Box(
              modifier = Modifier
                .matchParentSize()
                .background(
                  brush = Brush.radialGradient(
                    colors = listOf(
                      surfaceColor.copy(alpha = 0.86f + 0.10f * clampedProgress),
                      containerTint.copy(alpha = 0.48f - 0.28f * clampedProgress),
                    ),
                  ),
                )
                .blur((10f * (1f - clampedProgress * 0.45f)).dp),
            )

            Layout(
              content = {
                // Child 0: Collapsed circular button icon
                Box(
                  contentAlignment = Alignment.Center,
                  modifier = Modifier
                    .size(48.dp)
                    .graphicsLayer {
                      alpha = iconAlpha
                      scaleX = iconScale
                      scaleY = iconScale
                      rotationZ = iconRotation
                    },
                ) {
                  Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = stringResource(R.string.cd_more_options),
                    tint = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.size(22.dp),
                  )
                }

                // Child 1: Expanded menu content (mounted while open or collapsing)
                if (showMenuContent) {
                  CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Column(
                      modifier = Modifier
                        .width(targetMenuWidth)
                        .padding(vertical = 6.dp)
                        .graphicsLayer {
                          alpha = menuAlpha
                          translationY = (1f - menuAlpha) * -10f
                        },
                    ) {
                      DropdownMenuItem(
                        text = {
                          Text(
                            text = stringResource(R.string.action_reload),
                            style = MaterialTheme.typography.bodyMedium,
                          )
                        },
                        leadingIcon = {
                          Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = null,
                          )
                        },
                        enabled = menuExpanded,
                        onClick = {
                          menuExpanded = false
                          onReload()
                        },
                        modifier = Modifier.testTag("menu_reload_item"),
                      )
                      DropdownMenuItem(
                        text = {
                          Text(
                            text = stringResource(R.string.action_restart_server),
                            style = MaterialTheme.typography.bodyMedium,
                          )
                        },
                        leadingIcon = {
                          Icon(
                            imageVector = Icons.Rounded.RestartAlt,
                            contentDescription = null,
                          )
                        },
                        enabled = menuExpanded,
                        onClick = {
                          menuExpanded = false
                          onRestartServer()
                        },
                        modifier = Modifier.testTag("menu_restart_item"),
                      )
                      DropdownMenuItem(
                        text = {
                          Text(
                            text = stringResource(R.string.action_replace_database),
                            style = MaterialTheme.typography.bodyMedium,
                          )
                        },
                        leadingIcon = {
                          Icon(
                            imageVector = Icons.Rounded.Storage,
                            contentDescription = null,
                          )
                        },
                        enabled = menuExpanded,
                        onClick = {
                          menuExpanded = false
                          onReplaceDatabase()
                        },
                        modifier = Modifier.testTag("menu_replace_db_item"),
                      )

                      HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                      )

                      Row(
                        modifier = Modifier
                          .fillMaxWidth()
                          .padding(horizontal = 16.dp, vertical = 6.dp)
                          .testTag("menu_ip_item"),
                        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                      ) {
                        Text(
                          text = stringResource(R.string.label_ip),
                          style = MaterialTheme.typography.bodySmall,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                          modifier = Modifier.weight(1f),
                        )
                        Text(
                          text = hostIp,
                          style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            fontFeatureSettings = "tnum",
                            textDirection = TextDirection.Ltr,
                          ),
                          color = if (isHotspotIp) {
                            MaterialTheme.colorScheme.primary
                          } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                          },
                        )
                      }

                      Row(
                        modifier = Modifier
                          .fillMaxWidth()
                          .padding(horizontal = 16.dp, vertical = 8.dp)
                          .testTag("menu_port_footer"),
                        horizontalArrangement = Arrangement.spacedBy(16.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                      ) {
                        Text(
                          text = stringResource(R.string.label_port),
                          style = MaterialTheme.typography.bodySmall,
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                          modifier = Modifier.weight(1f),
                        )
                        Text(
                          text = port.toString(),
                          style = MaterialTheme.typography.labelMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Medium,
                            fontSize = 13.sp,
                            fontFeatureSettings = "tnum",
                            textDirection = TextDirection.Ltr,
                          ),
                          color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                      }
                    }
                  }
                }
              },
            ) { measurables, constraints ->
              val iconPlaceable = measurables[0].measure(
                Constraints.fixed(collapsedSizePx, collapsedSizePx),
              )
              val menuPlaceable = measurables.getOrNull(1)?.measure(
                constraints.copy(minWidth = 0, minHeight = 0),
              )

              val targetW = menuPlaceable?.width ?: collapsedSizePx
              val targetH = menuPlaceable?.height ?: collapsedSizePx
              val currentW = (collapsedSizePx + (targetW - collapsedSizePx) * morphProgress)
                .roundToInt()
                .coerceAtLeast(collapsedSizePx)
              val currentH = (collapsedSizePx + (targetH - collapsedSizePx) * morphProgress)
                .roundToInt()
                .coerceAtLeast(collapsedSizePx)

              layout(currentW, currentH) {
                if (menuPlaceable != null && menuAlpha > 0.01f) {
                  menuPlaceable.placeRelative(0, 0)
                }
                if (iconAlpha > 0.01f) {
                  iconPlaceable.placeRelative(0, 0)
                }
              }
            }
          }
        }
      }
    }
  }
}

@Composable
private fun StartingView(phase: StartupPhase) {
  Box(
    modifier = Modifier
      .fillMaxSize()
      .padding(24.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      shape = RoundedCornerShape(20.dp),
      tonalElevation = 2.dp,
      modifier = Modifier
        .fillMaxWidth()
        .widthIn(max = 420.dp)
        .testTag("starting_card"),
    ) {
      Column(
        modifier = Modifier.padding(28.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
      ) {
        CircularProgressIndicator(
          color = MaterialTheme.colorScheme.primary,
          strokeWidth = 3.dp,
        )
        Text(
          text = stringResource(R.string.status_starting_title),
          style = MaterialTheme.typography.titleMedium,
        )
        Text(
          text = when (phase) {
            StartupPhase.PREPARING_ASSETS -> stringResource(R.string.status_preparing_assets)
            StartupPhase.STARTING_SERVER -> stringResource(R.string.status_starting_server)
            StartupPhase.REPLACING_DATABASE -> stringResource(R.string.status_replacing_database)
          },
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
      }
    }
  }
}

@Composable
private fun ErrorView(
  message: String,
  onRetry: () -> Unit,
) {
  Box(
    modifier = Modifier
      .fillMaxSize()
      .padding(24.dp),
    contentAlignment = Alignment.Center,
  ) {
    Surface(
      shape = RoundedCornerShape(20.dp),
      tonalElevation = 2.dp,
      modifier = Modifier
        .fillMaxWidth()
        .widthIn(max = 480.dp)
        .testTag("error_card"),
    ) {
      Column(
        modifier = Modifier.padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
      ) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
          Icon(
            imageVector = Icons.Rounded.ErrorOutline,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
          )
          Text(
            text = stringResource(R.string.error_startup_title),
            style = MaterialTheme.typography.titleMedium,
          )
        }
        Surface(
          shape = RoundedCornerShape(12.dp),
          color = MaterialTheme.colorScheme.surfaceVariant,
          modifier = Modifier
            .fillMaxWidth()
            .height(160.dp),
        ) {
          Text(
            text = message.ifBlank { stringResource(R.string.error_generic_message) },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier
              .padding(12.dp)
              .verticalScroll(rememberScrollState()),
          )
        }
        Button(
          onClick = onRetry,
          modifier = Modifier
            .align(Alignment.End)
            .testTag("retry_button"),
        ) {
          Text(text = stringResource(R.string.action_retry))
        }
      }
    }
  }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun EduPixelWebView(
  baseUrl: String,
  port: Int,
  reloadNonce: Int,
) {
  var progress by remember { mutableIntStateOf(0) }
  var canGoBack by remember { mutableStateOf(false) }
  var webViewRef by remember { mutableStateOf<WebView?>(null) }
  var pendingFileCallback by remember { mutableStateOf<ValueCallback<Array<Uri>>?>(null) }

  val photoPickerLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.PickVisualMedia(),
  ) { uri ->
    pendingFileCallback?.onReceiveValue(if (uri != null) arrayOf(uri) else null)
    pendingFileCallback = null
  }

  BackHandler(enabled = canGoBack) {
    webViewRef?.goBack()
  }

  LaunchedEffect(reloadNonce) {
    if (reloadNonce > 0) {
      webViewRef?.reload()
    }
  }

  DisposableEffect(Unit) {
    onDispose {
      pendingFileCallback?.onReceiveValue(null)
      pendingFileCallback = null
    }
  }

  Box(modifier = Modifier.fillMaxSize()) {
    AndroidView(
      modifier = Modifier
        .fillMaxSize()
        .testTag("edupixel_webview"),
      factory = { context ->
        WebView(context).apply {
          layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
          )
          isFocusable = true
          isFocusableInTouchMode = true

          // Scaffold already handles safeDrawing insets (status/nav bars + IME).
          ViewCompat.setOnApplyWindowInsetsListener(this) { _, _ ->
            WindowInsetsCompat.CONSUMED
          }

          settings.javaScriptEnabled = true
          settings.domStorageEnabled = true
          settings.useWideViewPort = true
          settings.loadWithOverviewMode = true
          settings.layoutAlgorithm = WebSettings.LayoutAlgorithm.TEXT_AUTOSIZING
          settings.allowFileAccess = false
          settings.allowContentAccess = false
          CookieManager.getInstance().setAcceptCookie(true)
          CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)

          val allowedOrigin = "http://127.0.0.1:$port"
          val supportsModernBridge =
            WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) &&
              WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)

          if (supportsModernBridge) {
            WebViewCompat.addWebMessageListener(
              this,
              WEB_PRINT_BRIDGE_NAME,
              setOf(allowedOrigin),
            ) { view, message, sourceOrigin, _, _ ->
              if (
                message.data == WEB_PRINT_COMMAND &&
                sourceOrigin.scheme == "http" &&
                sourceOrigin.host == "127.0.0.1" &&
                sourceOrigin.port == port
              ) {
                view.post { createWebPrintJob(view) }
              }
            }
            WebViewCompat.addDocumentStartJavaScript(
              this,
              WINDOW_PRINT_OVERRIDE_JS,
              setOf(allowedOrigin),
            )
          } else {
            addJavascriptInterface(
              LegacyPrintJsInterface(
                webView = this,
                allowedPort = port,
              ),
              LEGACY_PRINT_BRIDGE_NAME,
            )
          }

          webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView?, newProgress: Int) {
              progress = newProgress
            }

            override fun onShowFileChooser(
              webView: WebView?,
              filePathCallback: ValueCallback<Array<Uri>>,
              fileChooserParams: FileChooserParams?,
            ): Boolean {
              pendingFileCallback?.onReceiveValue(null)
              pendingFileCallback = filePathCallback
              photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
              )
              return true
            }
          }
          webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(
              view: WebView,
              request: WebResourceRequest,
            ): Boolean {
              val uri = request.url
              return uri.scheme != "http" || uri.host != "127.0.0.1" || uri.port != port
            }

            override fun onPageCommitVisible(view: WebView, url: String?) {
              if (!supportsModernBridge && isAllowedLocalUrl(url, port)) {
                view.evaluateJavascript(WINDOW_PRINT_OVERRIDE_JS, null)
              }
            }

            override fun onPageFinished(view: WebView, url: String?) {
              canGoBack = view.canGoBack()
              CookieManager.getInstance().flush()
              if (!supportsModernBridge && isAllowedLocalUrl(url, port)) {
                view.evaluateJavascript(WINDOW_PRINT_OVERRIDE_JS, null)
              }
            }
          }
          webViewRef = this
          loadUrl(baseUrl)
        }
      },
      update = { view ->
        canGoBack = view.canGoBack()
      },
      onRelease = { view ->
        view.stopLoading()
        view.destroy()
        if (webViewRef === view) {
          webViewRef = null
        }
      },
    )

    if (progress in 1..99) {
      LinearProgressIndicator(
        progress = { progress / 100f },
        modifier = Modifier
          .fillMaxWidth()
          .height(2.dp)
          .align(Alignment.TopCenter),
      )
    }
  }
}

private const val WEB_PRINT_BRIDGE_NAME = "EduPixelPrintBridge"
private const val LEGACY_PRINT_BRIDGE_NAME = "AndroidPrint"
private const val WEB_PRINT_COMMAND = "print"

internal const val WINDOW_PRINT_OVERRIDE_JS = """
(function() {
  if (window.__edupixelPrintInstalled) return;
  window.__edupixelPrintInstalled = true;
  window.print = function() {
    try {
      window.dispatchEvent(new Event('beforeprint'));
    } catch (e) {}
    if (window.$WEB_PRINT_BRIDGE_NAME && typeof window.$WEB_PRINT_BRIDGE_NAME.postMessage === 'function') {
      window.$WEB_PRINT_BRIDGE_NAME.postMessage('$WEB_PRINT_COMMAND');
    } else if (window.$LEGACY_PRINT_BRIDGE_NAME && typeof window.$LEGACY_PRINT_BRIDGE_NAME.printPage === 'function') {
      window.$LEGACY_PRINT_BRIDGE_NAME.printPage();
    }
    try {
      window.dispatchEvent(new Event('afterprint'));
    } catch (e) {}
  };
})();
"""

private class LegacyPrintJsInterface(
  private val webView: WebView,
  private val allowedPort: Int,
) {
  @JavascriptInterface
  fun printPage() {
    webView.post {
      if (isAllowedLocalUrl(webView.url, allowedPort)) {
        createWebPrintJob(webView)
      }
    }
  }
}

private fun isAllowedLocalUrl(url: String?, allowedPort: Int): Boolean {
  if (url.isNullOrBlank()) return false
  val uri = runCatching { url.toUri() }.getOrNull() ?: return false
  return uri.scheme == "http" && uri.host == "127.0.0.1" && uri.port == allowedPort
}

internal fun buildPrintJobName(appName: String, pageTitle: String?): String {
  val sanitizedTitle = pageTitle
    ?.trim()
    ?.takeIf { it.isNotEmpty() }
    ?.take(80)
  return if (sanitizedTitle != null) {
    "$appName - $sanitizedTitle"
  } else {
    "$appName Document"
  }
}

private fun createWebPrintJob(webView: WebView) {
  if (!webView.isAttachedToWindow) return
  val printContext = findActivity(webView.context) ?: webView.context
  val printManager = printContext.getSystemService(Context.PRINT_SERVICE) as? PrintManager ?: return
  val jobName = buildPrintJobName(
    appName = printContext.getString(R.string.app_name),
    pageTitle = webView.title,
  )
  val printAdapter = webView.createPrintDocumentAdapter(jobName)
  printManager.print(
    jobName,
    printAdapter,
    PrintAttributes.Builder().build(),
  )
}

private tailrec fun findActivity(context: Context): Activity? = when (context) {
  is Activity -> context
  is ContextWrapper -> findActivity(context.baseContext)
  else -> null
}
