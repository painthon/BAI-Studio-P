package com.bai.studio.domain.model

/**
 * Physical navigation buttons and rotary encoder inputs for LilyGO T-Embed CC1101 Plus.
 */
enum class DeviceRemoteButton(
    val label: String
) {
    UP("Up"),
    DOWN("Down"),
    LEFT("Left"),
    RIGHT("Right"),
    OK("OK"),
    BACK("Back")
}
