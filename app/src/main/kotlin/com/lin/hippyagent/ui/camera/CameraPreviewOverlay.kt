package com.lin.hippyagent.ui.camera

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.view.ViewGroup
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.lin.hippyagent.R
import com.lin.hippyagent.core.camera.CameraFramePusher

/**
 * 相机预览浮层：CameraX 绑定预览 + 图像分析。
 *
 * - [onFrameCaptured] 收到节流后的预览位图（约 2 帧/秒），供 UI 侧使用；
 * - [framePusher] 收到每一帧（JPEG 编码），推送链路写入 VisionFrameBuffer，供视觉感知使用；
 * - 权限被拒时只显示提示文案，不崩不空转。
 */
@Composable
fun CameraPreviewOverlay(
    isActive: Boolean,
    onFrameCaptured: (Bitmap) -> Unit,
    modifier: Modifier = Modifier,
    framePusher: CameraFramePusher? = null,
    onClose: (() -> Unit)? = null,
) {
    if (!isActive) return

    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var permissionGranted by remember { mutableStateOf(context.hasCameraPermission()) }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted -> permissionGranted = granted }

    LaunchedEffect(Unit) {
        if (!permissionGranted) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    var frameCount by remember { mutableIntStateOf(0) }
    val previewView = remember { PreviewView(context) }

    DisposableEffect(permissionGranted) {
        if (!permissionGranted) return@DisposableEffect onDispose { }
        val source = CameraXFrameSource(
            context = context,
            lifecycleOwner = lifecycleOwner,
            previewView = previewView,
            onPreviewFrame = { bitmap ->
                frameCount++
                onFrameCaptured(bitmap)
            },
        )
        source.start { frame -> framePusher?.onFrame(frame) }
        onDispose { source.stop() }
    }

    Surface(
        modifier = modifier.size(120.dp, 160.dp),
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 4.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (permissionGranted) {
                AndroidView(
                    factory = { previewView.also { view ->
                        view.layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                    } },
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Text(
                    text = stringResource(R.string.chat_camera_permission_needed),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(8.dp),
                )
            }
            Text(
                text = stringResource(R.string.camera_frame_count, frameCount),
                style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomCenter).padding(4.dp),
            )
            if (onClose != null) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.align(Alignment.TopEnd),
                ) {
                    Icon(Icons.Default.Close, contentDescription = stringResource(R.string.common_close))
                }
            }
        }
    }
}

private fun Context.hasCameraPermission(): Boolean =
    ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
