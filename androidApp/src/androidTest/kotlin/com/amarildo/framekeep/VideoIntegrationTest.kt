package com.amarildo.framekeep

import android.content.Intent
import android.net.Uri
import android.media.MediaMetadataRetriever
import android.os.SystemClock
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
        if (node.text?.toString()?.startsWith(text) == true && (text != "+" || node.text.toString() == text)) return node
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

    @Test
    fun sharedVideoCanBePlayedExportedAndReopenedWithoutDuplication() {
        val file = File(context.cacheDir, "fixture.mp4")
        instrumentation.context.assets.open(file.name).use { input ->
            file.outputStream().use { input.copyTo(it) }
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, Uri.fromFile(file))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val activity = instrumentation.startActivitySync(intent)
        try {
            waitFor("Create clip")
            if (find(ui.rootInActiveWindow, "1.1×") == null) click("+")
            waitFor("1.1×")
            click("Create clip")
            waitFor("Estimated size")
            click("Export clip")
            waitFor("Actual size")
            assertTrue(waitFor("Set up email").isVisibleToUser)
            val draft = File(context.filesDir, "draft.mp4")
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(draft.path)
                assertTrue(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes")
                assertTrue(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes")
                val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                assertTrue("Clip duration: $duration", duration in 7900..8100)
            } finally {
                reader.release()
            }
            click("Cancel")
            click("Library")
            waitFor("fixture.mp4")
            click("fixture.mp4")
            waitFor("1.1×")
            click("Library")
            waitFor("fixture.mp4")
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
            file.delete()
        }
    }
}
