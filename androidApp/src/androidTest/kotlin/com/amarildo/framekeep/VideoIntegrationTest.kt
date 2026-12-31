package com.amarildo.framekeep

import android.content.Intent
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.SystemClock
import android.graphics.Rect
import android.view.MotionEvent
import android.view.InputDevice
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VideoIntegrationTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val ui = instrumentation.uiAutomation

    private fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.contentDescription?.toString() == text || node.text?.toString() == text) return node
        if (text.endsWith(":") && node.text?.toString()?.startsWith(text) == true) return node
        for (index in 0 until node.childCount) {
            find(node.getChild(index), text)?.let { return it }
        }
        return null
    }

    private fun labels(node: AccessibilityNodeInfo?): List<String> {
        if (node == null) return emptyList()
        return listOfNotNull(node.text?.toString()) + (0 until node.childCount).flatMap { labels(node.getChild(it)) }
    }

    private fun waitFor(text: String): AccessibilityNodeInfo {
        val deadline = SystemClock.elapsedRealtime() + 20000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (android.os.Build.VERSION.SDK_INT >= 33) ui.clearCache()
            find(ui.rootInActiveWindow, text)?.let { return it }
            SystemClock.sleep(100)
        }
        error("Missing $text in ${labels(ui.rootInActiveWindow)}")
    }

    private fun click(text: String) {
        var node: AccessibilityNodeInfo? = waitFor(text)
        while (node != null) {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
            node = node.parent
        }
        error("Could not tap $text")
    }

    private fun longPress(text: String) {
        var node: AccessibilityNodeInfo? = waitFor(text)
        while (node != null) {
            if (node.isLongClickable && node.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)) return
            node = node.parent
        }
        error("Could not long press $text")
    }

    private fun shortenClip() {
        val bounds = Rect()
        waitFor("Clip timeline").getBoundsInScreen(bounds)

        assertTrue(bounds.toString(), bounds.width() > 0 && bounds.height() > 0)
        val start = SystemClock.uptimeMillis()
        for (step in 0..20) {
            val action = when (step) {
                0 -> MotionEvent.ACTION_DOWN
                20 -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val x = bounds.left + bounds.width() * (0.01f + step * 0.025f)
            val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, bounds.centerY().toFloat(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue(ui.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
            SystemClock.sleep(15)
        }
    }

    private fun importFixture(name: String): android.app.Activity {
        val file = File(context.cacheDir, name)
        instrumentation.context.assets.open(file.name).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, Uri.fromFile(file))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return instrumentation.startActivitySync(intent)
    }

    @Test
    fun silenceIsSkippedOnlyWhenEnabled() {
        val activity = importFixture("silence.mp4")
        try {
            waitFor("silence.mp4")
            click("silence.mp4")
            waitFor("Create clip")
            click("Pause")
            waitFor("Play")
            click("Back 15 seconds")
            if (find(ui.rootInActiveWindow, "1.1×") != null) {
                click("1.1×")
                click("Decrease speed")
            } else {
                click("1.0×")
            }
            click("Skip pauses")
            waitFor("00:12 left")
            val start = SystemClock.elapsedRealtime()
            click("Play")
            waitFor("00:09")
            assertTrue("The quiet stretch should be skipped", SystemClock.elapsedRealtime() - start < 6500)
            click("Pause")
            click("Skip pauses")
            click("Back 15 seconds")
            waitFor("00:12 left")
            click("Stop playback")
            waitFor("Import video")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            File(context.cacheDir, "silence.mp4").delete()
        }
    }

    @Test
    fun sharedVideoCanBeTrimmedExportedAndReopened() {
        val activity = importFixture("fixture.mp4")
        val file = File(context.cacheDir, "fixture.mp4")
        val intent = activity.intent
        try {
            waitFor("Import video")
            waitFor("fixture.mp4")
            click("fixture.mp4")
            waitFor("Create clip")
            waitFor("00:01")
            click("Pause")
            waitFor("Play")
            if (find(ui.rootInActiveWindow, "1.1×") == null) {
                click("1.0×")
                click("Increase speed")
                waitFor("1.1×")
                click("1.1×")
            }
            waitFor("1.1×")
            click("Library")
            waitFor("Import video")
            waitFor("Play")
            click("1.1×")
            click("Increase speed")
            waitFor("1.2×")
            click("Decrease speed")
            waitFor("1.1×")
            click("Back 15 seconds")
            waitFor("Play")
            click("fixture.mp4")
            waitFor("Create clip")
            waitFor("Play")
            waitFor("Decrease speed")
            click("Create clip")
            waitFor("Estimated size:")
            shortenClip()
            val afterDrag = labels(ui.rootInActiveWindow)
            click("Export clip")
            waitFor("Actual size:")
            click("Open outbox")
            assertTrue(waitFor("Set up email").isVisibleToUser)
            click("Back")
            waitFor("Actual size:")
            val draft = File(context.filesDir, "draft.mp4")
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(draft.path)
                assertTrue(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
                assertTrue(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("Clip duration: $duration. Selection: $afterDrag. Result: ${labels(ui.rootInActiveWindow)}", duration in 3600..4600)
            } finally {
                reader.release()
            }
            click("Cancel")
            click("Library")
            waitFor("Import video")
            waitFor("fixture.mp4")
            click("fixture.mp4")
            waitFor("1.1×")
            click("Library")
            waitFor("Import video")
            val second = File(context.cacheDir, "second.mp4")
            file.copyTo(second, overwrite = true)
            second.appendBytes(byteArrayOf(0))
            try {
                context.startActivity(Intent(intent).putExtra(Intent.EXTRA_STREAM, Uri.fromFile(second)))
                waitFor("second.mp4")
                waitFor("Import video")
                assertTrue(labels(ui.rootInActiveWindow).count { it == "fixture.mp4" } == 2)
                longPress("second.mp4")
                click("Mark as watched")
                waitFor("Completed")
                waitFor("Stop playback")
                longPress("second.mp4")
                click("Delete")
                waitFor("Delete video?")
                click("Delete")
            } finally {
                second.delete()
            }
            click("Stop playback")
            longPress("fixture.mp4")
            click("Mark as watched")
            waitFor("Completed")
            longPress("fixture.mp4")
            click("Mark as unwatched")
            waitFor("00:00 / 00:08")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            file.delete()
        }
    }
}
