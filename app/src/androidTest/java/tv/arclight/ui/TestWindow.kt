package tv.arclight.ui

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.UiAutomation
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/** Nougat can keep the previous dialog's root cached even after the underlying
 * activity has regained focus. Look up the active application window explicitly. */
internal fun UiAutomation.activeRoot(): AccessibilityNodeInfo? {
    if (Build.VERSION.SDK_INT >= 26) return rootInActiveWindow
    val flag = AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
    val info = serviceInfo
    if (info.flags and flag == 0) {
        info.flags = info.flags or flag
        serviceInfo = info
    }
    return windows.firstOrNull { it.isFocused && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }?.root
        ?: rootInActiveWindow
}
