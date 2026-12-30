package com.amarildo.framekeep

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.UIKitView
import androidx.compose.ui.window.ComposeUIViewController
import platform.Foundation.NSBundle
import platform.UIKit.UIView

interface AppleVideoPlatform : VideoPlatform {
    fun readAudio(path: String, startMs: Long, sink: AppleAudioSink): Boolean
    fun surface(preview: Boolean): UIView
    fun thumbnail(path: String, midpointMs: Long): UIView
}

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
@Composable
internal actual fun VideoSurface(platform: VideoPlatform, preview: Boolean, modifier: Modifier) {
    UIKitView(factory = { (platform as AppleVideoPlatform).surface(preview) }, modifier = modifier)
}

fun MainViewController(model: FrameKeep) = ComposeUIViewController {
    val version = NSBundle.mainBundle.objectForInfoDictionaryKey("CFBundleShortVersionString") as? String
    App(model, version.orEmpty())
}

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
@Composable
internal actual fun VideoThumbnail(platform: VideoPlatform, path: String, midpointMs: Long, modifier: Modifier) {
    UIKitView(factory = { (platform as AppleVideoPlatform).thumbnail(path, midpointMs) }, modifier = modifier)
}
