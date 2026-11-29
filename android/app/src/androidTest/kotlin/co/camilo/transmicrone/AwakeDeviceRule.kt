package co.camilo.transmicrone

import androidx.test.platform.app.InstrumentationRegistry
import java.io.FileInputStream
import org.junit.rules.ExternalResource

/**
 * Prepares the device so the test window can take input focus.
 *
 * Without focus the IME never opens. Focus is lost to a sleeping screen, an
 * insecure keyguard, or a system window such as the notification shade or a
 * "System UI isn't responding" dialog on a slow emulator.
 */
class AwakeDeviceRule : ExternalResource() {
    override fun before() {
        shell("input keyevent KEYCODE_WAKEUP")
        shell("wm dismiss-keyguard")
        shell("am broadcast -a android.intent.action.CLOSE_SYSTEM_DIALOGS")
    }

    /** The window that currently holds input focus, for failure messages. */
    fun focusedWindow(): String =
        shell("dumpsys window").lineSequence()
            .firstOrNull { "mCurrentFocus" in it }?.trim() ?: "mCurrentFocus unknown"

    private fun shell(command: String): String {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        return automation.executeShellCommand(command).use { descriptor ->
            FileInputStream(descriptor.fileDescriptor).use { it.readBytes().decodeToString() }
        }
    }
}
